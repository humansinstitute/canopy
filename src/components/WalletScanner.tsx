import { useEffect, useRef, useState } from "react";

const icons = {
  camera: "M8 3H3v5m13-5h5v5M3 16v5h5m13-5v5h-5M3 12h18",
  keyboard: "M2 5h20v14H2zM6 9h.1M10 9h.1M14 9h.1M18 9h.1M6 12h.1M10 12h.1M14 12h.1M18 12h.1M8 15h8",
  paste: "M9 4H5v16h5M9 2h6v4H9zM15 4h3v3M13 10h8v12h-8z",
  photo: "M3 3h18v18H3zM3 17l6-6 5 5 3-3 4 4M16 7v1",
  copy: "M8 8h13v13H8zM16 5V3H3v13h2",
  share: "M12 15V2m-5 5 5-5 5 5M6 10H3v11h18V10h-3",
  refresh: "M20 5v5h-5M20 10a8 8 0 1 0 0 5",
  settings: "M3 6h5m4 0h9M3 12h11m4 0h3M3 18h4m4 0h10M8 4v4m8 2v4m-7 2v4",
  bolt: "M14 2 4 14h7l-1 8 10-12h-7z",
  back: "m14 5-7 7 7 7",
  up: "m6 15 6-6 6 6",
  edit: "M4 16 17 3l4 4L8 20l-5 1zM14 6l4 4",
};

export function WalletIcon({ name }: { name: keyof typeof icons }) {
  return <svg width="22" height="22" viewBox="0 0 24 24" stroke="currentColor" fill="none" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true"><path d={icons[name]} /></svg>;
}

// QR frames never leave this device. Load the decoder only for a scan or selected photo.
async function decode(frame: HTMLVideoElement | ImageBitmap, width: number, height: number, bound: number) {
  const { default: jsQR } = await import("jsqr");
  const canvas = document.createElement("canvas");
  const scale = Math.min(1, bound / Math.max(width, height));
  canvas.width = Math.round(width * scale);
  canvas.height = Math.round(height * scale);
  const ctx = canvas.getContext("2d")!;
  ctx.drawImage(frame, 0, 0, canvas.width, canvas.height);
  const image = ctx.getImageData(0, 0, canvas.width, canvas.height);
  return jsQR(image.data, image.width, image.height)?.data;
}

interface Props {
  onRead(value: string): void;
  onManual(message?: string): void;
  onScan(): void;
  scanning: boolean;
  disabled: boolean;
}

export function WalletScanner({ onRead, onManual, onScan, scanning, disabled }: Props) {
  const video = useRef<HTMLVideoElement>(null);
  const file = useRef<HTMLInputElement>(null);
  const capture = useRef<HTMLInputElement>(null);
  const [photoOnly, setPhotoOnly] = useState(() => !navigator.mediaDevices?.getUserMedia);
  const [live, setLive] = useState(false);
  const callbacks = useRef({ onRead, onManual });
  callbacks.current = { onRead, onManual };
  const generation = useRef(0);
  useEffect(() => {
    const current = ++generation.current;
    const camera = video.current;
    if (!camera || disabled || !scanning) return () => { generation.current++; };
    let stream: MediaStream | undefined;
    let timer = 0;
    function stop() {
      window.clearTimeout(timer);
      stream?.getTracks().forEach(track => track.stop());
      if (camera) camera.srcObject = null;
    }
    function hide() {
      if (document.hidden) callbacks.current.onManual();
    }
    async function start() {
      try {
        stream = await navigator.mediaDevices.getUserMedia({ video: { facingMode: { ideal: "environment" } }, audio: false });
        if (current !== generation.current) { stream.getTracks().forEach(track => track.stop()); return; }
        camera!.srcObject = stream;
        await camera!.play();
        if (current !== generation.current) return;
        setLive(true);
        async function scan() {
          try {
            const result = camera!.readyState >= 2 && await decode(camera!, camera!.videoWidth, camera!.videoHeight, 800);
            if (current !== generation.current) return;
            if (result) callbacks.current.onRead(result);
            else timer = window.setTimeout(scan, 240);
          } catch {
            if (current === generation.current) callbacks.current.onManual("Couldn’t read the camera. Paste a payment or choose a photo.");
          }
        }
        void scan();
      } catch {
        if (current === generation.current) {
          setPhotoOnly(true);
          callbacks.current.onManual("Live scanning unavailable. Take a QR photo, choose an image or paste.");
        }
      }
    }
    setLive(false);
    document.addEventListener("visibilitychange", hide);
    void start();
    return () => { generation.current++; document.removeEventListener("visibilitychange", hide); stop(); };
  }, [scanning, disabled]);

  async function read(source?: File) {
    const current = generation.current;
    try {
      if (source && (!/^image\/(png|jpeg|webp)$/i.test(source.type) || source.size > 15_000_000)) {
        onManual("Choose a JPG, PNG or WebP image under 15 MB."); return;
      }
      const bitmap = source ? await createImageBitmap(source) : undefined;
      try {
        const value = bitmap ? await decode(bitmap, bitmap.width, bitmap.height, 1800) : await navigator.clipboard.readText();
        if (current !== generation.current) return;
        if (value) onRead(value);
        else onManual(source ? "No QR code found. Try another photo." : "Your clipboard is empty.");
      } finally { bitmap?.close(); }
    } catch {
      if (current === generation.current) onManual(source ? "Couldn’t read this image." : "Paste into the field below.");
    }
  }

  return <>
    {scanning && <div className="wallet-viewfinder">
      <video ref={video} muted playsInline aria-label="Lightning QR scanner" />
      <div className="wallet-target" aria-hidden="true"><i/><i/><i/><i/></div>
      <p>{live ? "Scan a Lightning QR code" : "Waiting for camera…"}</p>
    </div>}
    <div className="wallet-tools">
      <button disabled={disabled} onClick={() => scanning ? onManual() : photoOnly ? capture.current?.click() : onScan()}><WalletIcon name={scanning ? "keyboard" : "camera"}/>{scanning ? "Type" : photoOnly ? "Camera" : "Scan"}</button>
      <button disabled={disabled} onClick={() => read()}><WalletIcon name="paste"/>Paste</button>
      <button disabled={disabled} onClick={() => file.current?.click()}><WalletIcon name="photo"/>Photo</button>
      <input hidden type="file" aria-label="Capture payment QR" accept="image/*" capture="environment" ref={capture} onChange={e => {
        const photo = e.target.files?.[0];
        e.target.value = "";
        if (photo) void read(photo);
      }} />
      <input hidden type="file" aria-label="QR code photo" accept="image/png,image/jpeg,image/webp" ref={file} onChange={e => {
        const photo = e.target.files?.[0];
        e.target.value = "";
        if (photo) void read(photo);
      }} />
    </div>
  </>;
}
