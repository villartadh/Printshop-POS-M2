import {
  BarcodeFormat, BinaryBitmap, DecodeHintType, HybridBinarizer,
  MultiFormatOneDReader, RGBLuminanceSource,
} from '@zxing/library';

const hints = new Map([[DecodeHintType.POSSIBLE_FORMATS, [BarcodeFormat.EAN_13, BarcodeFormat.CODE_128]]]);

// Only called on bounded, local inventory frames. This never selects or receives stock.
export function readInventoryBarcode(rgba: Uint8ClampedArray, width: number, height: number): string | undefined {
  const gray = new Uint8ClampedArray(width * height);
  for (let i = 0; i < gray.length; i++) {
    const pos = i * 4;
    gray[i] = rgba[pos + 3] < 128 ? 255 : (rgba[pos] * 2 + rgba[pos + 1] * 4 + rgba[pos + 2]) / 7;
  }
  const reader = new MultiFormatOneDReader(hints);
  const bitmap = new BinaryBitmap(new HybridBinarizer(new RGBLuminanceSource(gray, width, height)));
  try { return reader.decode(bitmap, hints).getText(); }
  catch { return undefined; }
}
