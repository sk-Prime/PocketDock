const out = document.getElementById('count');
let n = 0;
try { n = Number(localStorage.getItem('tally')) || 0; } catch (e) {}

function show(value) {
  n = Math.max(0, value);
  out.textContent = String(n).padStart(4, '0');
  try { localStorage.setItem('tally', n); } catch (e) {}
}

document.getElementById('add').onclick = () => show(n + 1);
document.getElementById('undo').onclick = () => show(n - 1);
document.getElementById('reset').onclick = () => show(0);
show(n);
