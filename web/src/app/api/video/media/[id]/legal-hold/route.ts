import { NextResponse } from "next/server";
import { proxyUser } from "@/lib/userBackend";
export async function PUT(request: Request, context: { params: Promise<{ id: string }> }) {
  const { id }=await context.params;
  const reader=request.body?.getReader();let size=0;const chunks: Uint8Array[]=[];
  if(reader)while(true){const {done,value}=await reader.read();if(done)break;size+=value.length;if(size>4096){await reader.cancel();return NextResponse.json({message:"Hold request is too large"},{status:413});}chunks.push(value);}
  try {
    const bytes=new Uint8Array(size);let offset=0;for(const chunk of chunks){bytes.set(chunk,offset);offset+=chunk.length;}
    const body=JSON.parse(new TextDecoder().decode(bytes));
    if(typeof body.enabled!=="boolean"||typeof body.reason!=="string")throw Error("Invalid hold");
    return proxyUser(`/api/v1/video/media/${encodeURIComponent(id)}/legal-hold`,{method:"PUT",body:JSON.stringify({enabled:body.enabled,reason:body.reason})});
  }catch{return NextResponse.json({message:"Choose a hold state and provide a reason"},{status:400});}
}
