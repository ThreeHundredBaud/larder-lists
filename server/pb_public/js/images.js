// Pictures in the browser: shrinking a photo before it's uploaded, and preparing book pages for
// Claude to read. Browsers turn phone photos the right way up as they open them.

/** A picture file, shrunk to at most [maxSide] pixels on its long side, as a JPEG Blob. */
export async function shrink(file, maxSide, quality = 0.85) {
  let bitmap;
  try {
    bitmap = await createImageBitmap(file, { imageOrientation: "from-image" });
  } catch (_) {
    throw new Error(`${file.name || "That file"} isn't a picture this browser can open.`);
  }
  const scale = Math.min(1, maxSide / Math.max(bitmap.width, bitmap.height));
  const canvas = document.createElement("canvas");
  canvas.width = Math.round(bitmap.width * scale);
  canvas.height = Math.round(bitmap.height * scale);
  const ctx = canvas.getContext("2d");
  ctx.drawImage(bitmap, 0, 0, canvas.width, canvas.height);
  bitmap.close && bitmap.close();
  return new Promise((resolve, reject) =>
    canvas.toBlob((blob) => (blob ? resolve(blob) : reject(new Error("Couldn't prepare the picture."))), "image/jpeg", quality));
}

/** A recipe photo, ready to upload (the same size the phone app uses). */
export const recipePhoto = (file) => shrink(file, 1600, 0.85);

/** A book page for Claude to read, as base64 JPEG (the most Claude looks at without shrinking it). */
export async function pageForReading(file) {
  return blobToBase64(await shrink(file, 1568, 0.82));
}

/** A file's contents as base64 (without the "data:…;base64," part). */
export function blobToBase64(blob) {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(String(reader.result).split(",")[1] || "");
    reader.onerror = () => reject(new Error("Couldn't read that file."));
    reader.readAsDataURL(blob);
  });
}

/** A small preview address for a picture file (freed when the page changes). */
export function previewUrl(file) {
  return URL.createObjectURL(file);
}
