import {useEffect, useRef, useState} from 'react';

function usableCode(raw: string | undefined) {
  const value = raw?.trim();
  return value && value.length <= 140 && !/[\u0000-\u001f\u007f]/.test(value) ? value : null;
}

export function ScanQrImage({onCode, inventoryBarcodes = false}: {
  onCode:(code:string)=>void;
  inventoryBarcodes?: boolean;
}) {
  const target = inventoryBarcodes ? 'QR code or barcode' : 'QR code';
  const unavailable = `Camera unavailable. Use a ${target} image, USB scanner, or enter the code manually.`;
  async function getDecoder() {
    const [{default: qr}, linear] = await Promise.all([
      import('jsqr'),
      inventoryBarcodes ? import('../../services/inventoryBarcodeReader.ts') : Promise.resolve(null),
    ]);
    return (data:Uint8ClampedArray,width:number,height:number)=>{
      const value=usableCode(qr(data,width,height)?.data);
      if (value) return {value,read:'QR'};
      const barcode=usableCode(linear?.readInventoryBarcode(data,width,height));
      return barcode ? {value:barcode,read:'Barcode'} : null;
    };
  }
  const operation = useRef(0);
  const [status,setStatus]=useState('');
  const [camera,setCamera]=useState(false);
  const video=useRef<HTMLVideoElement>(null);
  const stream=useRef<MediaStream | null>(null);
  const timer=useRef<number | undefined>(undefined);
  function releaseCamera() {
    if (timer.current !== undefined) window.clearTimeout(timer.current);
    timer.current=undefined;
    stream.current?.getTracks().forEach(track=>track.stop());
    stream.current=null;
    if (video.current) video.current.srcObject=null;
  }
  useEffect(()=>{
    function onHidden() {
      if (!document.hidden) return;
      operation.current++;
      releaseCamera();
      setCamera(false);
      setStatus('');
    }
    document.addEventListener('visibilitychange',onHidden);
    return ()=>{
      document.removeEventListener('visibilitychange',onHidden);
      operation.current++;
      releaseCamera();
    };
  },[]);
  async function startCamera() {
    const request=++operation.current;
    setCamera(true);
    setStatus('Waiting for camera access…');
    try {
      if (!navigator.mediaDevices?.getUserMedia) throw new Error('Camera not available');
      const media=await navigator.mediaDevices.getUserMedia({audio:false,video:{width:{ideal:640},height:{ideal:480}}});
      if (request!==operation.current || !video.current) {
        media.getTracks().forEach(track=>track.stop());
        if (request!==operation.current) return;
        throw new Error('Camera preview not available');
      }
      stream.current=media;
      const preview=video.current;
      preview.srcObject=media;
      await preview.play();
      const decode=await getDecoder();
      if (request!==operation.current) return;
      const canvas=document.createElement('canvas');
      const ctx=canvas.getContext('2d',{willReadFrequently:true});
      if (!ctx) throw new Error('Camera reader not available');
      setStatus(`Hold a ${target} in view.`);
      const fail=()=>{
        if (request!==operation.current) return;
        operation.current++;
        releaseCamera();
        setCamera(false);
        setStatus(unavailable);
      };
      for (const track of media.getVideoTracks()) track.addEventListener('ended',fail,{once:true});
      function readFrame() {
        if (request!==operation.current) return;
        try {
          if (preview.videoWidth && preview.videoHeight && ctx) {
            const scale=Math.min(1,640/Math.max(preview.videoWidth,preview.videoHeight));
            canvas.width=Math.max(1,Math.round(preview.videoWidth*scale));
            canvas.height=Math.max(1,Math.round(preview.videoHeight*scale));
            ctx.drawImage(preview,0,0,canvas.width,canvas.height);
            const {data}=ctx.getImageData(0,0,canvas.width,canvas.height);
            const result=decode(data,canvas.width,canvas.height);
            if (result) {
              operation.current++;
              releaseCamera();
              setCamera(false);
              setStatus(`${result.read} read. Review the code before continuing.`);
              onCode(result.value);
              return;
            }
          }
          timer.current=window.setTimeout(readFrame,250);
        } catch { fail(); }
      }
      readFrame();
    } catch {
      if (request!==operation.current) return;
      operation.current++;
      releaseCamera();
      setCamera(false);
      setStatus(unavailable);
    }
  }
  async function scan(file:File) {
    const request = ++operation.current;
    setStatus(`Reading ${target} image…`);
    let bitmap: ImageBitmap | undefined;
    try {
      if (!/^image\/(png|jpeg|webp)$/.test(file.type) || file.size>5*1024*1024)
        throw new Error('Choose a PNG, JPEG or WebP image no larger than 5 MB.');
      bitmap = await createImageBitmap(file, {resizeWidth:1024, resizeQuality:'high'});
      if (bitmap.height > 4096) throw new Error(`Crop the image around the ${target} and try again.`);
      const canvas=document.createElement('canvas');
      canvas.width=bitmap.width; canvas.height=bitmap.height;
      const ctx=canvas.getContext('2d',{willReadFrequently:true});
      if (!ctx) throw new Error('Image scanning is unavailable here. Paste the code instead.');
      ctx.drawImage(bitmap,0,0);
      const decode=await getDecoder();
      const {data}=ctx.getImageData(0,0,canvas.width,canvas.height);
      const result=decode(data,canvas.width,canvas.height);
      if (!result)
        throw new Error(`No usable ${target} found. Try a clear crop or enter the code manually.`);
      if (request===operation.current) {onCode(result.value);setStatus(`${result.read} read. Review the code before continuing.`);}
    } catch (error) {
      if (request===operation.current) setStatus(error instanceof Error ? error.message : 'Unable to read this image.');
    } finally { bitmap?.close(); }
  }
  return <div className="space-y-1">
    <label className="block text-sm">{inventoryBarcodes ? 'Read a QR or barcode image' : 'Read a QR image'}
      <input disabled={camera} type="file" accept="image/png,image/jpeg,image/webp" className="block w-full text-sm" onChange={event=>{
        const file=event.currentTarget.files?.[0];
        event.currentTarget.value='';
        if (file) void scan(file);
      }} />
    </label>
    <button type="button" className="underline text-sm" onClick={()=>{
      if (camera) {
        operation.current++;
        releaseCamera();
        setCamera(false);
        setStatus('');
      } else void startCamera();
    }}>{camera ? (inventoryBarcodes ? 'Stop inventory camera' : 'Stop QR camera') : (inventoryBarcodes ? 'Start inventory camera' : 'Start QR camera')}</button>
    <video hidden={!camera} ref={video} muted playsInline autoPlay aria-label={inventoryBarcodes ? "Live inventory camera preview" : "Live QR camera preview"} className="w-full max-w-xs rounded" />
    {status && <p role="status" className="text-sm">{status}</p>}
  </div>;
}
