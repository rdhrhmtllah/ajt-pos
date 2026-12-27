<script>
  // Setelan toko bersama: dipakai semua HP kasir (struk, nama toko). Setelan printer tetap diatur di tiap HP.
  import Status from './Status.svelte'
  import { get, post } from './api.js'
  let { version, onchange } = $props()

  let data = $state(null)
  let error = $state('')
  let form = $state(null)
  const load = async () => {
    try { data = await get('toko'); error = ''; form = { ...data.store } }
    catch (e) { if (!data) error = e.message }
  }
  $effect(() => { void version; load() })
  let msg = $state({ ok: '', err: '' })
  let busy = $state(false)
  async function save(e) {
    e.preventDefault(); msg = { ok: '', err: '' }
    if (!form.name.trim()) { msg.err = 'Isi nama toko.'; return }
    if (!Number.isInteger(form.return_days) || form.return_days < 0 || form.return_days > 365) { msg.err = 'Batas retur 0–365 hari.'; return }
    busy = true
    try { const r = await post('toko', form); msg.ok = r.message; await load(); onchange?.() }
    catch (err) { msg.err = err.message } finally { busy = false }
  }
</script>

{#if !form}<Status {error} onretry={load} rows={3} />
{:else}
<form class="card card-pad toko" onsubmit={save} novalidate aria-labelledby="h-toko">
  <div class="card-head"><h2 id="h-toko">Setelan toko</h2><span class="muted t-body-s">berlaku di semua HP kasir</span></div>
  <fieldset disabled={!data.bisaKelola}>
    <label class="lbl" for="t-n">Nama toko</label>
    <div class="field"><input id="t-n" bind:value={form.name} /></div>
    <label class="lbl" for="t-a">Alamat</label>
    <div class="field"><input id="t-a" bind:value={form.address} /></div>
    <div class="grid">
      <div><label class="lbl" for="t-p">WhatsApp / telepon</label><div class="field"><input id="t-p" inputmode="tel" bind:value={form.phone} /></div></div>
      <div><label class="lbl" for="t-w">Website</label><div class="field"><input id="t-w" inputmode="url" bind:value={form.website} placeholder="www.…" /></div></div>
    </div>
    <div class="grid">
      <div><label class="lbl" for="t-o">Jam buka</label><div class="field"><input id="t-o" bind:value={form.open_hours} placeholder="mis. Senin–Sabtu 08.00–21.00" /></div></div>
      <div><label class="lbl" for="t-g">Garansi servis</label><div class="field"><input id="t-g" bind:value={form.service_warranty} placeholder="mis. 7 hari" /></div></div>
    </div>
    <div class="grid">
      <div><label class="lbl" for="t-r">Batas retur barang (hari)</label><div class="field"><input id="t-r" type="number" min="0" max="365" bind:value={form.return_days} /></div></div>
    </div>
    <label class="lbl" for="t-f">Catatan di bawah struk</label>
    <div class="field"><input id="t-f" bind:value={form.footer} placeholder="mis. Terima kasih" /></div>
    <p class="lbl">Gaya struk</p>
    <div class="seg" role="radiogroup" aria-label="Gaya struk">
      <label><input type="radio" name="gaya" value="STANDARD" bind:group={form.receipt_style} /><span>Standar</span></label>
      <label><input type="radio" name="gaya" value="COMPACT" bind:group={form.receipt_style} /><span>Ringkas</span></label>
    </div>
  </fieldset>
  {#if msg.err}<p class="msg err" role="alert">{msg.err}</p>{/if}
  {#if msg.ok}<p class="msg ok" role="status">{msg.ok}</p>{/if}
  {#if data.bisaKelola}<button class="btn filled" type="submit" disabled={busy}>{busy ? 'Menyimpan…' : 'Simpan setelan toko'}</button>
  {:else}<p class="muted t-body-s">Hanya akun dengan izin mengatur setelan yang bisa mengubah ini.</p>{/if}
  <p class="muted t-body-s note">Printer, lebar kertas, logo, cetak otomatis, dan potong kertas tetap diatur di masing-masing HP karena bergantung pada printernya.</p>
</form>
{/if}

<style>
  .toko { max-width: 720px }
  fieldset { border: 0; padding: 0; margin: 0 }
  .lbl { display: block; font-size: 13px; font-weight: 500; margin: var(--s2) 0 6px }
  .field { margin-bottom: var(--s2) }
  .grid { display: grid; grid-template-columns: 1fr 1fr; gap: var(--s3) }
  .seg { display: inline-flex; border: 1px solid var(--outline); border-radius: var(--r-full, 999px); overflow: hidden; margin-bottom: var(--s3) }
  .seg label { position: relative; cursor: pointer }
  .seg input { position: absolute; opacity: 0; inset: 0 }
  .seg span { display: inline-flex; align-items: center; min-height: 40px; padding: 0 var(--s4); font-weight: 500 }
  .seg label + label span { border-left: 1px solid var(--outline) }
  .seg input:checked + span { background: var(--secondary-container); color: var(--on-secondary-container) }
  .seg input:focus-visible + span { outline: 2px solid var(--primary); outline-offset: -2px }
  .check { display: flex; gap: var(--s3); align-items: center; min-height: 40px; cursor: pointer; margin-bottom: var(--s3) }
  .check input { width: 18px; height: 18px; accent-color: var(--primary) }
  .btn.filled { width: 100% }
  .note { margin-top: var(--s3) }
  .msg { margin: 0 0 var(--s3); padding: var(--s3); border-radius: var(--r-m); font-size: 14px }
  .msg.err { background: var(--danger-c); color: var(--on-danger-c) } .msg.ok { background: var(--success-c); color: var(--on-success-c) }
  @media (max-width: 599px) { .grid { grid-template-columns: 1fr; gap: 0 } }
</style>
