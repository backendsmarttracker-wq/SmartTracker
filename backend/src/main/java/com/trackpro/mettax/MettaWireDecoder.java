package com.trackpro.mettax;

import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.ByteToMessageDecoder;
import java.util.List;

/**
 * Splits escaped control frames and bounded 64 KiB attachment blocks, including partial TCP reads.
 */
public class MettaWireDecoder extends ByteToMessageDecoder {
  private boolean rejected;
  @Override
  protected void decode(ChannelHandlerContext ctx, ByteBuf in, List<Object> out) {
    if (!in.isReadable()) return;
    if(rejected){in.skipBytes(in.readableBytes());return;}
    int start = in.readerIndex();
    if (in.getUnsignedByte(start) == 0x7e) {
      int end = -1;
      for (int i = start + 1; i < in.writerIndex(); i++)
        if (in.getUnsignedByte(i) == 0x7e) {
          end = i;
          break;
        }
      if (end < 0) {
        if (in.readableBytes() > 2100) reject(ctx,in,"Oversized MettaX frame");
        return;
      }
      if (end == start + 1) {
        in.skipBytes(1);
        return;
      }
      if (end - start > 2100) reject(ctx,in,"Oversized MettaX frame");
      byte[] wire = new byte[end - start + 1];
      in.readBytes(wire);
      out.add(wire);
    } else {
      if (in.readableBytes() < 4) return;
      if (in.getInt(start) != 0x30316364)
        reject(ctx,in,"Unexpected wire header");
      if (in.readableBytes() < 62) return;
      long length = in.getUnsignedInt(start + 58);
      if (length > 65536) reject(ctx,in,"Oversized attachment block");
      if (in.readableBytes() < 62 + length) return;
      byte[] wire = new byte[(int) (62 + length)];
      in.readBytes(wire);
      out.add(wire);
    }
  }
  private void reject(ChannelHandlerContext context,ByteBuf input,String reason){
    rejected=true;input.skipBytes(input.readableBytes());context.executor().execute(context::close);throw new IllegalArgumentException(reason);
  }
}
