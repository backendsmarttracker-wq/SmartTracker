#!/usr/bin/env python3
"""Commissioned test recorder: JT808, real H.264 JT1078, alarm attachments and admitted recording FTP.

Use a dedicated licensed commissioning camera/account. This sends synthetic positions and a
snapshot event; it must never impersonate a customer's physical tracker. Authentication and FTP
credentials stay in memory and are never printed. The server commissioning window must be open.
"""
import argparse,datetime,ftplib,io,json,re,select,socket,struct,threading,time
from pathlib import Path

def bcd(value,width):
    if not value.isdigit() or len(value)>width*2:raise ValueError('Invalid terminal digits')
    return bytes.fromhex(value.zfill(width*2))

def timestamp(value=None):
    return bytes.fromhex((value or datetime.datetime.now(datetime.timezone.utc)).strftime('%y%m%d%H%M%S'))

def lp(value):
    encoded=value.encode('gbk')
    if len(encoded)>255:raise ValueError('String too large')
    return bytes([len(encoded)])+encoded

class Reader:
    def __init__(self,data):self.data=data;self.offset=0
    def take(self,count):
        if self.offset+count>len(self.data):raise ValueError('Truncated message')
        value=self.data[self.offset:self.offset+count];self.offset+=count;return value
    def byte(self):return self.take(1)[0]
    def word(self):return struct.unpack('>H',self.take(2))[0]
    def text(self):return self.take(self.byte()).decode('gbk')

def encode(terminal,message,sequence,body=b'',modern=False):
    if len(body)>1023:raise ValueError('Simulator frame is too large')
    header=struct.pack('>HH',message,len(body)|(0x4000 if modern else 0))
    header+=(b'\x01' if modern else b'')+bcd(terminal,10 if modern else 6)+struct.pack('>H',sequence)
    packet=header+body;checksum=0
    for value in packet:checksum^=value
    packet+=bytes([checksum]);return b'\x7e'+packet.replace(b'\x7d',b'\x7d\x01').replace(b'\x7e',b'\x7d\x02')+b'\x7e'

def decode(wire):
    raw=wire[1:-1].replace(b'\x7d\x02',b'\x7e').replace(b'\x7d\x01',b'\x7d');checksum=0
    for value in raw:checksum^=value
    if checksum:raise ValueError('Invalid reply checksum')
    reader=Reader(raw[:-1]);message=reader.word();flags=reader.word();modern=bool(flags&0x4000)
    if modern:reader.byte()
    terminal=reader.take(10 if modern else 6).hex();sequence=reader.word()
    if flags&0x2000:reader.take(4)
    body=reader.take(flags&1023)
    if reader.offset!=len(reader.data):raise ValueError('Unexpected reply length')
    return message,sequence,body,terminal,modern

class Frames:
    def __init__(self,connection):self.connection=connection;self.buffer=bytearray()
    def read(self,timeout=10):
        deadline=time.monotonic()+timeout
        while True:
            start=self.buffer.find(0x7e)
            if start>=0:
                if start:del self.buffer[:start]
                end=self.buffer.find(0x7e,1)
                if end==1:del self.buffer[:1];continue
                if end>1:
                    packet=bytes(self.buffer[:end+1]);del self.buffer[:end+1];return decode(packet)
            left=deadline-time.monotonic()
            if left<=0:return None
            if not select.select([self.connection],[],[],left)[0]:return None
            data=self.connection.recv(8192)
            if not data:raise EOFError('Recorder connection closed')
            self.buffer.extend(data)
            if len(self.buffer)>1024*1024:raise ValueError('Reply buffer exceeded')

def access_units(data):
    matches=list(re.finditer(b'\x00\x00\x00\x01|\x00\x00\x01',data));units=[];current=bytearray()
    for index,match in enumerate(matches):
        end=matches[index+1].start() if index+1<len(matches) else len(data);nal=data[match.end()]&31
        if nal==9 and current:units.append(bytes(current));current.clear()
        current.extend(data[match.start():end])
    if current:units.append(bytes(current))
    if not units or not any(unit[match.end()]&31==5 for unit in units for match in re.finditer(b'\x00\x00\x00\x01|\x00\x00\x01',unit)):raise ValueError('A real Annex-B H.264 clip with keyframes is required')
    return units

def media_packets(terminal,channel,unit,sequence,clock,iframe_gap=0,frame_gap=200):
    nals=[unit[match.end()]&31 for match in re.finditer(b'\x00\x00\x00\x01|\x00\x00\x01',unit)];kind=0 if 5 in nals else 1
    chunks=[unit[offset:offset+950] for offset in range(0,len(unit),950)]
    for index,chunk in enumerate(chunks):
        fragment=0 if len(chunks)==1 else 1 if index==0 else 2 if index==len(chunks)-1 else 3
        last=index==len(chunks)-1
        header=struct.pack('>IBBH',0x30316364,0x81,98|(0x80 if last else 0),(sequence+index)&65535)+bcd(terminal,6)+bytes([channel,(kind<<4)|fragment])
        yield header+struct.pack('>QHHH',clock,min(65535,iframe_gap),frame_gap,len(chunk))+chunk

class Recorder:
    def __init__(self,args):
        self.args=args;self.clip=Path(args.clip).read_bytes();self.units=access_units(self.clip);self.stop=threading.Event();self.lock=threading.Lock();self.sequence=100;self.connection=None;self.threads=[];self.video_stops={};self.jobs={};self.job_states={};self.job_threads={};self.parameters={0x55:struct.pack('>I',80)}
        self.playbacks={};self.video_pauses={}
        self.results={'authenticated':False,'capabilitiesSent':0,'attachmentFiles':0,'ftpFiles':0,'jt1078Packets':0,'jt1078Bytes':0,'errors':[]}
    def send(self,message,body=b''):
        with self.lock:
            self.sequence=(self.sequence+1)&65535;self.connection.sendall(encode(self.args.terminal,message,self.sequence,body,self.args.modern));return self.sequence
    def ack(self,message,sequence,result=0):self.send(0x0001,struct.pack('>HHB',sequence,message,result))
    def capabilities(self):self.send(0x1003,bytes([6,1,0,1,0,80,1,98,1,self.args.channels]));self.results['capabilitiesSent']+=1
    def spawn(self,action,*args):
        def run():
            try:action(*args)
            except Exception as error:
                if not self.stop.is_set():self.results['errors'].append(type(error).__name__)
        thread=threading.Thread(target=run,daemon=True);self.threads.append(thread);thread.start();return thread
    def position(self,alarm=False):
        now=datetime.datetime.now(datetime.timezone.utc);lat,lon=6.4541,3.3947
        body=struct.pack('>IIIIHHH',0,2,int(lat*1e6),int(lon*1e6),10,0,0)+timestamp(now)
        if alarm:
            identifier=b'STSIM01'+timestamp(now)+bytes([1,1,0])
            alert=struct.pack('>IBBB',int(time.time())&0xffffffff,1,17,1)+bytes(5)+struct.pack('>BHII',0,10,int(lat*1e6),int(lon*1e6))+timestamp(now)+bytes(2)+identifier
            body+=bytes([0x64,len(alert)])+alert
        self.send(0x0200,body)
    def attachments(self,body):
        reader=Reader(body);host=reader.text();port=reader.word();reader.word();identifier=reader.take(16);number=reader.take(32);reader.take(16);name='simulator-alarm.h264';encoded_name=name.encode('ascii')
        with socket.create_connection((host,port),timeout=10) as connection:
            frames=Frames(connection);sequence=1
            def signal(message,payload):
                nonlocal sequence
                sequence+=1;connection.sendall(encode(self.args.terminal,message,sequence,payload,self.args.modern));reply=frames.read()
                if reply is None:raise TimeoutError('Attachment reply deadline')
                return reply
            signal(0x1210,b'SIM0001'+identifier+number+bytes([0,1])+lp(name)+struct.pack('>I',len(self.clip)))
            info=lp(name)+bytes([2])+struct.pack('>I',len(self.clip));signal(0x1211,info)
            def chunks(offset,length):
                for start in range(offset,offset+length,65536):
                    data=self.clip[start:min(offset+length,start+65536)];connection.sendall(struct.pack('>I',0x30316364)+encoded_name.ljust(50,b'\0')+struct.pack('>II',start,len(data))+data)
            chunks(0,len(self.clip))
            for attempt in range(3):
                reply=signal(0x1212,info)
                if reply[0]!=0x9212:raise ValueError('Wrong attachment completion reply')
                reader=Reader(reply[2]);reader.text();reader.byte();result=reader.byte();missing=reader.byte()
                if result==0 and missing==0:self.results['attachmentFiles']+=1;return
                for _ in range(missing):offset=struct.unpack('>I',reader.take(4))[0];length=struct.unpack('>I',reader.take(4))[0];chunks(offset,length)
            raise ValueError('Attachment retransmission limit')
    def ftp(self,sequence,body):
        reader=Reader(body);host=reader.text();port=reader.word();username=reader.text();password=reader.text();path=reader.text();self.jobs[sequence]=body
        try:
            with ftplib.FTP() as client:
                client.connect(host,port,timeout=15);client.login(username,password);client.cwd(path)
                client.storbinary('STOR simulator-recording.h264',io.BytesIO(self.clip),blocksize=1024)
            if self.job_states.get(sequence)=='ACTIVE':self.results['ftpFiles']+=1;self.send(0x1206,struct.pack('>HB',sequence,0))
        except Exception:
            if self.job_states.get(sequence) in ('PAUSED','CANCELLED'):return
            self.send(0x1206,struct.pack('>HB',sequence,1));raise
    def video(self,host,port,channel,duration=None,offset=0):
        previous=self.video_stops.get(channel)
        if previous:previous.set()
        stopping=threading.Event();self.video_stops[channel]=stopping;counter=0;frame=0;last_i=0
        with socket.create_connection((host,port),timeout=10) as connection:
            while not self.stop.is_set() and not stopping.is_set() and (duration is None or frame*.2<duration):
                if channel in self.video_pauses and self.video_pauses[channel].is_set():self.stop.wait(.05);continue
                unit=self.units[frame%len(self.units)];key=any(unit[match.end()]&31==5 for match in re.finditer(b'\x00\x00\x00\x01|\x00\x00\x01',unit))
                if key:last_i=frame
                for packet in media_packets(self.args.terminal,channel,unit,counter,1000+int(offset*1000)+frame*200,(frame-last_i)*200):
                    connection.sendall(packet);counter=(counter+1)&65535;self.results['jt1078Packets']+=1;self.results['jt1078Bytes']+=len(packet)-30
                frame+=1;self.stop.wait(.2)
    def command(self,message,sequence,body):
        if message==0x8001:return
        if message==0x9003:self.ack(message,sequence);self.capabilities()
        elif message==0x8104:
            self.ack(message,sequence);items=sorted(self.parameters.items())[:63];self.send(0x0104,struct.pack('>HB',sequence,len(items))+b''.join(struct.pack('>IB',key,len(value))+value for key,value in items))
        elif message==0x8103:
            reader=Reader(body)
            for _ in range(reader.byte()):key=struct.unpack('>I',reader.take(4))[0];self.parameters[key]=reader.take(reader.byte())
            self.ack(message,sequence)
        elif message in (0x8105,0x8203,0x8300,0x8900):self.ack(message,sequence)
        elif message==0x9208:self.ack(message,sequence);self.spawn(self.attachments,body)
        elif message==0x9206:self.ack(message,sequence);self.job_states[sequence]='ACTIVE';self.job_threads[sequence]=self.spawn(self.ftp,sequence,body)
        elif message==0x9205:
            self.ack(message,sequence);now=datetime.datetime.now(datetime.timezone.utc);info=bytes([1])+timestamp(now-datetime.timedelta(seconds=2))+timestamp(now)+bytes(8)+bytes([2,1,1])+struct.pack('>I',len(self.clip));self.send(0x1205,struct.pack('>HI',sequence,1)+info)
        elif message==0x9207:
            reader=Reader(body);job=reader.word();action=reader.byte();self.ack(message,sequence)
            if action in (0,2):self.job_states[job]='PAUSED' if action==0 else 'CANCELLED'
            elif action==1 and job in self.jobs:
                previous=self.job_threads.get(job);saved=self.jobs[job]
                def resume():
                    if previous and previous.is_alive():previous.join(timeout=20)
                    if previous and previous.is_alive():raise TimeoutError('Previous FTP transfer did not stop')
                    self.job_states[job]='ACTIVE';self.ftp(job,saved)
                self.job_threads[job]=self.spawn(resume)
        elif message==0x9101:
            reader=Reader(body);host=reader.text();port=reader.word();reader.word();channel=reader.byte();self.ack(message,sequence);self.spawn(self.video,host,port,channel)
        elif message==0x9201:
            reader=Reader(body);host=reader.text();port=reader.word();reader.word();channel=reader.byte();reader.take(5)
            begin=datetime.datetime.strptime(reader.take(6).hex(),'%y%m%d%H%M%S');end=datetime.datetime.strptime(reader.take(6).hex(),'%y%m%d%H%M%S')
            if end<=begin:raise ValueError('Invalid playback interval')
            self.playbacks[channel]=(host,port,begin,end);self.video_pauses[channel]=threading.Event();self.ack(message,sequence);self.spawn(self.video,host,port,channel,(end-begin).total_seconds())
        elif message==0x9202:
            reader=Reader(body);channel=reader.byte();action=reader.byte();reader.byte();target=reader.take(6);job=self.playbacks.get(channel)
            if job is None:self.ack(message,sequence,1);return
            if action==1:self.video_pauses[channel].set()
            elif action==0:self.video_pauses[channel].clear()
            elif action==2:
                if channel in self.video_stops:self.video_stops[channel].set()
                self.playbacks.pop(channel,None)
            elif action==5:
                seek=datetime.datetime.strptime(target.hex(),'%y%m%d%H%M%S');host,port,begin,end=job
                if not begin<=seek<end:self.ack(message,sequence,2);return
                self.video_pauses[channel].clear();self.spawn(self.video,host,port,channel,(end-seek).total_seconds(),(seek-begin).total_seconds())
            else:self.ack(message,sequence,3);return
            self.ack(message,sequence)
        elif message==0x9102:
            channel=body[0]
            if channel in self.video_stops:self.video_stops[channel].set()
            self.ack(message,sequence)
        else:self.ack(message,sequence,3)
    def run(self):
        with socket.create_connection((self.args.host,self.args.control_port),timeout=10) as connection:
            self.connection=connection;frames=Frames(connection);modern=self.args.modern
            registration=bytes(4)+b'STSYS'.ljust(11 if modern else 5,b'\0')+b'SIMULATOR'.ljust(30 if modern else 20,b'\0')+b'SIM0001'.ljust(30 if modern else 7,b'\0')+bytes([0])+b'SIMULATOR'
            self.send(0x0100,registration);reply=frames.read()
            if reply is None or reply[0]!=0x8100 or reply[2][2]!=0:raise ValueError('Open the enrolled test recorder commissioning window first')
            code=reply[2][3:];auth=bytes([len(code)])+code+b'999000000000001'+b'STSIM1'.ljust(20,b'\0') if modern else code
            self.send(0x0102,auth);reply=frames.read()
            if reply is None or reply[0]!=0x8001 or reply[2][-1]!=0:raise ValueError('Recorder authentication refused')
            self.results['authenticated']=True;self.capabilities();self.position(self.args.alarm)
            if self.args.probe_media:self.spawn(self.video,self.args.host,self.args.media_port,1,5)
            print(json.dumps({'state':'authenticated','terminal':self.args.terminal,'modern':modern}),flush=True)
            deadline=time.monotonic()+self.args.duration;heartbeat=time.monotonic()+5
            while time.monotonic()<deadline:
                reply=frames.read(.25)
                if reply:self.command(*reply[:3])
                if time.monotonic()>=heartbeat:self.send(0x0002);heartbeat=time.monotonic()+5
            self.stop.set()
            for thread in self.threads:thread.join(timeout=10)
        print(json.dumps(self.results),flush=True)
        return 1 if self.results['errors'] else 0

def main():
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('--host',required=True);parser.add_argument('--terminal',required=True);parser.add_argument('--control-port',type=int,default=5019);parser.add_argument('--media-port',type=int,default=5018);parser.add_argument('--modern',action='store_true');parser.add_argument('--channels',type=int,choices=range(1,33),default=4);parser.add_argument('--duration',type=int,default=90);parser.add_argument('--alarm',action='store_true');parser.add_argument('--probe-media',action='store_true');parser.add_argument('--clip',default=str(Path(__file__).parent/'fixtures/recorder-simulator.h264'));args=parser.parse_args()
    if not args.terminal.isdigit() or not 6<=len(args.terminal)<=12 or not 1<=args.duration<=3600:parser.error('Use a 6–12 digit test terminal and a duration of 1–3600 seconds')
    try:return Recorder(args).run()
    except Exception as error:print(json.dumps({'failed':type(error).__name__}),flush=True);return 1

if __name__=='__main__':raise SystemExit(main())
