<script>
  import { lowStock, rp } from './data.js'
  // Saran beli: sampai 2x minimum, dibulatkan ke kemasan pembelian
  const items = lowStock.map((p) => {
    const need = Math.max(p.min * 2 - p.avail, p.pack)
    const buy = Math.ceil(need / p.pack) * p.pack
    return { ...p, buy, total: buy * p.cost }
  })
  let ordered = $state({})
  let copied = $state('')
  const open = $derived(items.filter((p) => !ordered[p.name]))
  const total = $derived(open.reduce((a, p) => a + p.total, 0))

  async function copy() {
    const text = 'Daftar belanja AJT Elektronik\n' + open.map((p) => `- ${p.name}: ${p.buy} ${p.unit}`).join('\n')
    try { await navigator.clipboard.writeText(text); copied = 'Daftar tersalin' }
    catch { copied = 'Tidak bisa menyalin di sini' }
    setTimeout(() => (copied = ''), 2500)
  }
</script>

<div class="head">
  <h2 id="judul-stok">Perlu dibeli</h2>
  <a href="#stok" class="muted">Semua stok</a>
</div>

<div class="sum">
  <div><span class="muted">Perkiraan belanja</span><b>{rp(total)}</b><small>{open.length} barang, harga modal terakhir</small></div>
  <button class="copy" onclick={copy} disabled={!open.length}>{copied || 'Salin daftar belanja'}</button>
</div>

<ul>
  {#each items as p (p.name)}
    {@const done = !!ordered[p.name]}
    <li class:done>
      <div class="row">
        <span class="name">{p.name}</span>
        <span class="left" class:out={p.avail === 0}>{p.avail === 0 ? 'Habis' : `sisa ${p.avail} ${p.unit}`}</span>
      </div>
      <div class="meter" role="img" aria-label="sisa {p.avail} dari minimum {p.min} {p.unit}">
        <i style="width:{Math.max(p.avail ? 3 : 0, Math.min(100, (p.avail / p.min) * 100))}%" class:out={p.avail === 0}></i>
      </div>
      <div class="row sub">
        <span>beli <b>{p.buy} {p.unit}</b> · {rp(p.total)} <span class="sup">· {p.supplier}</span></span>
        <label class="tick"><input type="checkbox" bind:checked={ordered[p.name]} /> Sudah dipesan</label>
      </div>
    </li>
  {/each}
</ul>

<style>
  .sum { display: flex; align-items: center; justify-content: space-between; gap: 12px; margin: 14px 0 6px; padding: 14px 16px; border-radius: 16px; background: var(--bg) }
  .sum div { display: flex; flex-direction: column }
  .sum b { font-size: 24px; font-weight: 760; letter-spacing: -.02em; line-height: 1.2 }
  .sum small { font-size: 12px; color: var(--muted) }
  .copy { border: 0; border-radius: 999px; padding: 9px 16px; background: var(--pri); color: var(--onpri); font-size: 13px; font-weight: 600; cursor: pointer; white-space: nowrap }
  .copy:disabled { opacity: .5; cursor: default }
  ul { list-style: none; margin: 0; padding: 0 }
  li { padding: 12px 0; transition: opacity .25s }
  li + li { border-top: 1px solid var(--olv) }
  li.done { opacity: .5 }
  li.done .name { text-decoration: line-through }
  .row { display: flex; justify-content: space-between; align-items: baseline; gap: 8px; font-size: 14px }
  .name { font-weight: 600 }
  .left { font-size: 13px; font-weight: 600; color: var(--warn) }
  .left.out { color: var(--bad) }
  .meter { height: 6px; border-radius: 3px; background: var(--sec); margin: 7px 0 6px; overflow: hidden }
  .meter i { display: block; height: 100%; border-radius: 3px; background: var(--warn) }
  .meter i.out { background: var(--bad) }
  .sub { font-size: 12.5px; color: var(--muted) }
  .sub b { color: var(--text) }
  .tick { display: inline-flex; align-items: center; gap: 5px; white-space: nowrap; cursor: pointer; color: var(--text); font-weight: 550 }
  .tick input { width: 16px; height: 16px; accent-color: var(--pri); margin: 0 }
  @media (max-width: 700px) { .sup { display: none } }
</style>
