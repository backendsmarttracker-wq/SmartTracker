import importlib.util,struct,unittest,datetime,types
from unittest.mock import Mock
from pathlib import Path

spec=importlib.util.spec_from_file_location('recorder_simulator',Path(__file__).with_name('recorder-simulator.py'))
simulator=importlib.util.module_from_spec(spec);spec.loader.exec_module(simulator)

class RecorderSimulatorTest(unittest.TestCase):
    def test_recording_playback_pause_resume_seek_and_stop_use_the_requested_window(self):
        args=types.SimpleNamespace(clip=str(Path(__file__).with_name('fixtures')/'recorder-simulator.h264'),terminal='999000123456',modern=False)
        recorder=simulator.Recorder(args);recorder.ack=Mock();recorder.spawn=Mock();begin=datetime.datetime(2026,11,28,12);end=begin+datetime.timedelta(seconds=10)
        body=simulator.lp('127.0.0.1')+struct.pack('>HH',5264,0)+bytes([1,2,1,1,0,0])+simulator.timestamp(begin)+simulator.timestamp(end)
        recorder.command(0x9201,1,body);recorder.spawn.assert_called_with(recorder.video,'127.0.0.1',5264,1,10)
        for action,paused in ((1,True),(0,False)):
            recorder.command(0x9202,2,bytes([1,action,0])+bytes(6));self.assertEqual(paused,recorder.video_pauses[1].is_set())
        recorder.command(0x9202,3,bytes([1,5,0])+simulator.timestamp(begin+datetime.timedelta(seconds=3)));recorder.spawn.assert_called_with(recorder.video,'127.0.0.1',5264,1,7,3)
        recorder.command(0x9202,4,bytes([1,2,0])+bytes(6));self.assertNotIn(1,recorder.playbacks)
    def test_control_roundtrip_preserves_escaped_payload_and_both_header_formats(self):
        for modern in (False,True):
            wire=simulator.encode('999000123456',0x0900,7,b'\x7d\x7e\x00',modern)
            self.assertEqual((0x0900,7,b'\x7d\x7e\x00'),simulator.decode(wire)[:3]);self.assertIn(b'\x7d\x01',wire);self.assertIn(b'\x7d\x02',wire)
            damaged=bytearray(wire);damaged[-2]^=1
            with self.assertRaises(ValueError):simulator.decode(bytes(damaged))
    def test_real_h264_sample_has_ten_access_units_and_packetizes_losslessly(self):
        data=Path(__file__).with_name('fixtures').joinpath('recorder-simulator.h264').read_bytes();units=simulator.access_units(data);self.assertEqual(10,len(units))
        for unit in units:
            packets=list(simulator.media_packets('999000123456',32,unit,5,1000))
            self.assertEqual(unit,b''.join(packet[30:] for packet in packets))
            for packet in packets:
                self.assertEqual(b'01cd\x81',packet[:5]);self.assertEqual(98,packet[5]&127);self.assertEqual(32,packet[14]);self.assertEqual(1000,struct.unpack('>Q',packet[16:24])[0]);self.assertEqual(len(packet)-30,struct.unpack('>H',packet[28:30])[0]);self.assertLessEqual(len(packet)-30,950)
            if len(packets)>1:self.assertEqual(1,packets[0][15]&15);self.assertEqual(2,packets[-1][15]&15)

if __name__=='__main__':unittest.main()
