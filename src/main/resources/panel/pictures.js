// ---------- Pictures ----------
const MAX_PICTURES = 10;
/** Claude makes larger ones smaller itself, so the rest would only be carried around. */
const MAX_PICTURE_SIDE = 2576, MAX_PICTURE_BYTES = 3.7e6;
const PICTURE_TYPES = ['image/png', 'image/jpeg', 'image/gif', 'image/webp'];
const viewer = $('#viewer');

const isPicturePath = text => text.trim().split(/\r?\n/).every(line => /^(file:\/\/|\/|[a-z]:\\).*\.(png|jpe?g|gif|webp|bmp)$/i.test(line.trim()));
const dataUrl = blob => new Promise((resolve, reject) => {
  const reader = new FileReader();
  reader.onload = () => resolve(reader.result); reader.onerror = () => reject(reader.error);
  reader.readAsDataURL(blob);
});
/** Fails when the browser cannot show the file. */
async function readPicture(file) {
  const image = await createImageBitmap(file), scale = Math.min(1, MAX_PICTURE_SIDE / Math.max(image.width, image.height));
  if (scale === 1 && PICTURE_TYPES.includes(file.type) && file.size <= MAX_PICTURE_BYTES) return dataUrl(file);
  const canvas = new OffscreenCanvas(Math.max(1, Math.round(image.width * scale)), Math.max(1, Math.round(image.height * scale))), drawing = canvas.getContext('2d');
  drawing.drawImage(image, 0, 0, canvas.width, canvas.height);
  const png = await canvas.convertToBlob({ type: 'image/png' });
  if (png.size <= MAX_PICTURE_BYTES) return dataUrl(png);
  // JPEG has no transparency, which would turn black.
  drawing.globalCompositeOperation = 'destination-over'; drawing.fillStyle = '#fff'; drawing.fillRect(0, 0, canvas.width, canvas.height);
  return dataUrl(await canvas.convertToBlob({ type: 'image/jpeg', quality: .88 }));
}
/** Puts pictures into the draft of [tab]; each one has its place at once and appears when it has been read. */
function addPictures(files, tab = state.active) {
  tab.pictureProblem = files.length > MAX_PICTURES - tab.pictures.length ? t('tooManyPictures', MAX_PICTURES) : '';
  for (const file of files.slice(0, MAX_PICTURES - tab.pictures.length)) {
    const picture = { url: '' };
    picture.ready = readPicture(file).then(url => { picture.url = url; }, () => {
      tab.pictures = tab.pictures.filter(other => other !== picture); tab.pictureProblem = t('badPicture');
    }).then(() => drawPictures(tab));
    tab.pictures.push(picture);
  }
  drawPictures(tab);
}
function drawPictures(tab = state.active) {
  if (tab !== state.active) return;
  const strip = $('#pictures'), { pictures, pictureProblem } = tab;
  strip.hidden = !pictures.length && !pictureProblem;
  strip.replaceChildren(...pictures.map(picture => el('span', { className: 'picture' }, picture.url ? pictureButton(picture.url) : el('span', { className: 'loading' }),
    iconButton('cross', t('removePicture'), () => { tab.pictures = pictures.filter(other => other !== picture); tab.pictureProblem = ''; drawPictures(tab); input.focus(); }))),
    ...(pictureProblem ? [el('span', { className: 'bad', role: 'alert', textContent: pictureProblem })] : []));
  updateSend();
}
const pictureButton = url => el('button', { type: 'button', className: 'thumb', title: t('openPicture'), ariaLabel: t('openPicture'), onclick: () => openPicture(url) }, el('img', { src: url, alt: '' }));
function openPicture(url) {
  viewer.replaceChildren(el('img', { src: url, alt: t('picture') }));
  viewer.showModal();
}
viewer.addEventListener('click', () => viewer.close());
viewer.addEventListener('close', () => viewer.replaceChildren());
/** Above the text of a message. */
const showPictures = urls => urls.length && add(el('div', { className: 'pictures' }, ...urls.map(pictureButton)));
const picturesIn = blocks => blocks.filter(block => block.type === 'image' && block.source?.type === 'base64').map(({ source }) => `data:${source.media_type};base64,${source.data}`);

input.addEventListener('paste', event => {
  const text = event.clipboardData.getData('text/plain'), files = [...event.clipboardData.files].filter(file => file.type.startsWith('image/'));
  // Office programs add a picture of the copied text, and a file manager adds the path of the copied picture.
  if (text.trim() && !isPicturePath(text)) return;
  event.preventDefault();
  if (files.length) addPictures(files); else toChat({ type: 'pastePictures', text });
});
