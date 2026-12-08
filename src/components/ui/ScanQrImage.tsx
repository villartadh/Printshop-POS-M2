import {useEffect, useRef, useState} from 'react';

export function ScanQrImage({onCode}: {onCode:(code:string)=>void}) {
  const operation = useRef(0);
  const [status,setStatus]=useState('');
  useEffect(()=>()=>{operation.current++;},[]);
  async function scan(file:File) {
    const request = ++operation.current;
    setStatus('Reading QR image…');
    let bitmap: ImageBitmap | undefined;
    try {
      if (!/^image\/(png|jpeg|webp)$/.test(file.type) || file.size>5*1024*1024)
        throw new Error('Choose a PNG, JPEG or WebP image no larger than 5 MB.');
      bitmap = await createImageBitmap(file, {resizeWidth:1024, resizeQuality:'high'});
      if (bitmap.height > 4096) throw new Error('Crop the image around the QR code and try again.');
      const canvas=document.createElement('canvas');
      canvas.width=bitmap.width; canvas.height=bitmap.height;
      const ctx=canvas.getContext('2d',{willReadFrequently:true});
      if (!ctx) throw new Error('Image scanning is unavailable here. Paste the code instead.');
      ctx.drawImage(bitmap,0,0);
      const {default:decode}=await import('jsqr');
      const {data}=ctx.getImageData(0,0,canvas.width,canvas.height);
      const value=decode(data,canvas.width,canvas.height)?.data?.trim();
      if (!value || value.length>140 || /[\u0000-\u001f\u007f]/.test(value))
        throw new Error('No usable QR code found. Try a clear crop or enter the code manually.');
      if (request===operation.current) {onCode(value);setStatus('QR read. Review the code before continuing.');}
    } catch (error) {
      if (request===operation.current) setStatus(error instanceof Error ? error.message : 'Unable to read this image.');
    } finally { bitmap?.close(); }
  }
  return <div className="space-y-1">
    <label className="block text-sm">Read a QR image
      <input type="file" accept="image/png,image/jpeg,image/webp" className="block w-full text-sm" onChange={event=>{
        const file=event.currentTarget.files?.[0];
        event.currentTarget.value='';
        if (file) void scan(file);
      }} />
    </label>
    {status && <p role="status" className="text-sm">{status}</p>}
  </div>;
}
