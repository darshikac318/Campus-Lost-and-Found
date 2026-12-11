const $ = (s) => document.querySelector(s);
const grid = $('#grid');
const empty = $('#empty');
const addModal = $('#addModal');
const claimModal = $('#claimModal');
const addForm = $('#addForm');
const claimForm = $('#claimForm');

let view = [];            // items currently loaded from the server
let filter = 'ALL';
let sortByDate = false;
let photoData = '';

const esc = (s) => String(s ?? '').replace(/[&<>"']/g, (c) =>
  ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));

const fmtDate = (n) => {
  const s = String(n);
  return new Date(+s.slice(0, 4), +s.slice(4, 6) - 1, +s.slice(6, 8))
    .toLocaleDateString('en-IN', { day: 'numeric', month: 'short', year: 'numeric' });
};

function toast(msg, ok = true) {
  const t = document.createElement('div');
  t.className = 'toast ' + (ok ? 'ok' : 'err');
  t.textContent = msg;
  $('#toasts').appendChild(t);
  setTimeout(() => t.classList.add('hide'), 2800);
  setTimeout(() => t.remove(), 3200);
}

async function call(url, options) {
  const res = await fetch(url, options);
  const data = await res.json();
  if (!res.ok) throw new Error(data.error || 'Something went wrong');
  return data;
}
const get = (url) => call(url);
const post = (url, body = {}) => call(url, { method: 'POST', body: new URLSearchParams(body) });

// Wraps a handler so any error shows as a toast
const run = (fn) => async (...args) => {
  try { await fn(...args); } catch (e) { toast(e.message, false); }
};

// ---------- Rendering ----------
function show(list) {
  view = list;
  render();
}

function render() {
  const shown = view.filter((i) => filter === 'ALL' || i.type === filter);
  grid.innerHTML = '';
  empty.hidden = shown.length > 0;

  shown.forEach((it, i) => {
    // Lost items get "I found this"; unclaimed found items get "Claim"
    let action = '';
    if (it.type === 'LOST' && !it.resolved) {
      action = `<button class="btn small" data-found="${it.id}">I found this</button>`;
    } else if (it.type === 'FOUND' && !it.claimed) {
      action = `<button class="btn small" data-claim="${it.id}">Claim</button>`;
    }

    const badgeText = it.type === 'LOST' && it.resolved ? 'MATCHED' : it.type;
    const linkLine = it.linkedId ? `<p class="meta">🔗 Linked to item #${it.linkedId}</p>` : '';

    const card = document.createElement('article');
    card.className = 'card';
    card.style.animationDelay = Math.min(i * 70, 700) + 'ms';
    card.innerHTML = `
      <div class="photo">
        ${it.photo ? `<img src="${it.photo}" alt="${esc(it.name)}">` : '<span class="no-photo">📦</span>'}
        <span class="badge ${it.type.toLowerCase()}">${badgeText}</span>
        ${it.claimed ? '<span class="claimed">Claimed</span>' : ''}
      </div>
      <div class="body">
        <h3>#${it.id} ${esc(it.name)}</h3>
        <p class="meta">📍 ${esc(it.location)} &nbsp;·&nbsp; 📅 ${fmtDate(it.date)}</p>
        ${linkLine}
        ${it.description ? `<p class="desc">${esc(it.description)}</p>` : ''}
        <div class="foot">
          <span class="contact">☎ ${esc(it.contact)}</span>
          ${action}
        </div>
      </div>`;
    grid.appendChild(card);
  });
}

async function load() {
  const data = await get('/api/items' + (sortByDate ? '?sort=date' : ''));
  const all = data.items;
  $('#statTotal').textContent = all.length;
  $('#statLost').textContent = all.filter((i) => i.type === 'LOST').length;
  $('#statFound').textContent = all.filter((i) => i.type === 'FOUND').length;
  $('#statPending').textContent = data.pending;
  show(all);
}

// ---------- Search (server-side linear search) ----------
let timer;
$('#search').addEventListener('input', (e) => {
  clearTimeout(timer);
  timer = setTimeout(run(async () => {
    const q = e.target.value.trim();
    if (!q) return load();
    const data = await get('/api/search?' + new URLSearchParams({ name: q }));
    show(data.items);
  }), 250);
});

// ---------- Tabs ----------
document.querySelectorAll('.tab').forEach((tab) => {
  tab.onclick = () => {
    document.querySelectorAll('.tab').forEach((t) => t.classList.remove('active'));
    tab.classList.add('active');
    filter = tab.dataset.filter;
    render();
  };
});

// ---------- Sort (server-side merge sort) ----------
$('#sortBtn').onclick = run(async () => {
  sortByDate = !sortByDate;
  $('#sortBtn').textContent = sortByDate ? 'Sort by ID' : 'Sort by date';
  await load();
});

// ---------- Lookup by ID (server-side hashing) ----------
$('#lookupBtn').onclick = run(async () => {
  const id = $('#lookupId').value;
  if (!id) return;
  const it = await get('/api/lookup?' + new URLSearchParams({ id }));
  toast(`ID ${it.id}: ${it.name} (${it.type}) at ${it.location}`);
});

// ---------- Report item (new, or linked to a lost item) ----------
function openModal(modal) { modal.hidden = false; }
function closeModal(modal) { modal.hidden = true; }

function resetAddForm() {
  addForm.reset();
  addForm.linkedId.value = '';
  photoData = '';
  $('#photoPreview').classList.remove('show');
}

$('#addBtn').onclick = () => {
  resetAddForm();
  $('#addTitle').textContent = 'Report an item';
  openModal(addModal);
};

// "I found this" on a lost card: prefill name, location and description
// from the lost item, set type to FOUND, and remember the lost item's ID
function openFound(id) {
  const lost = view.find((i) => String(i.id) === String(id));
  if (!lost) return;
  resetAddForm();
  addForm.querySelector('input[name="type"][value="FOUND"]').checked = true;
  addForm.name.value = lost.name;
  addForm.location.value = lost.location;
  addForm.description.value = lost.description || '';
  const d = String(lost.date);
  addForm.date.value = `${d.slice(0, 4)}-${d.slice(4, 6)}-${d.slice(6, 8)}`;
  addForm.linkedId.value = lost.id;
  $('#addTitle').textContent = `I found: ${lost.name} (linked to lost item #${lost.id})`;
  openModal(addModal);
}

// Shrinks the photo in the browser so the upload stays small
function shrink(file) {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onerror = reject;
    reader.onload = () => {
      const img = new Image();
      img.onerror = reject;
      img.onload = () => {
        const scale = Math.min(1, 480 / Math.max(img.width, img.height));
        const canvas = document.createElement('canvas');
        canvas.width = Math.round(img.width * scale);
        canvas.height = Math.round(img.height * scale);
        canvas.getContext('2d').drawImage(img, 0, 0, canvas.width, canvas.height);
        resolve(canvas.toDataURL('image/jpeg', 0.8));
      };
      img.src = reader.result;
    };
    reader.readAsDataURL(file);
  });
}

$('#photoInput').onchange = run(async (e) => {
  const file = e.target.files[0];
  if (!file) return;
  photoData = await shrink(file);
  const preview = $('#photoPreview');
  preview.src = photoData;
  preview.classList.add('show');
});

addForm.onsubmit = run(async (e) => {
  e.preventDefault();
  const fd = new FormData(addForm);
  await post('/api/items', {
    type: fd.get('type'),
    name: fd.get('name'),
    location: fd.get('location'),
    date: fd.get('date'),
    contact: fd.get('contact'),
    description: fd.get('description'),
    photo: photoData,
    linkedId: fd.get('linkedId') || '0',
  });
  toast(fd.get('linkedId') ? 'Found report linked to the lost item' : 'Item reported successfully');
  closeModal(addModal);
  await load();
});

// ---------- Claims (circular queue) ----------
function openClaim(id = '') {
  claimForm.reset();
  claimForm.itemId.value = id;
  openModal(claimModal);
}
$('#claimBtn').onclick = () => openClaim();

grid.onclick = (e) => {
  const found = e.target.closest('[data-found]');
  if (found) return openFound(found.dataset.found);
  const claim = e.target.closest('[data-claim]');
  if (claim) openClaim(claim.dataset.claim);
};

claimForm.onsubmit = run(async (e) => {
  e.preventDefault();
  const data = await post('/api/claims', {
    itemId: claimForm.itemId.value,
    who: claimForm.who.value,
  });
  toast(data.message);
  closeModal(claimModal);
  await load();
});

$('#processBtn').onclick = run(async () => {
  const data = await post('/api/claims/process');
  toast(data.message);
  await load();
});

// ---------- Delete last added (array stack, LIFO) ----------
$('#undoBtn').onclick = run(async () => {
  const data = await post('/api/undo');
  toast(data.message);
  await load();
});

// ---------- Modal close handling ----------
document.querySelectorAll('.modal').forEach((modal) => {
  modal.onclick = (e) => { if (e.target === modal) closeModal(modal); };
});
document.querySelectorAll('[data-close]').forEach((btn) => {
  btn.onclick = () => closeModal(btn.closest('.modal'));
});

// ---------- Start ----------
run(load)();