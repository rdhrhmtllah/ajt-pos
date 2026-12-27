<script>
  // Peran (RBAC) dan kebijakan (ABAC). Server mengecek ulang setiap tindakan dari HP dengan aturan ini.
  import Icon from './Icon.svelte'
  import Status from './Status.svelte'
  import { get, post } from './api.js'
  let { version } = $props()

  let data = $state(null)
  let error = $state('')
  let selId = $state('')
  const load = async () => {
    try { data = await get('peran'); error = ''; if (!selId || !data.roles.some((r) => r.id === selId)) pick(data.roles[0]) }
    catch (e) { if (!data) error = e.message }
  }
  $effect(() => { void version; load() })

  let form = $state(null)
  let msg = $state({ ok: '', err: '' })
  let busy = $state(false)
  const num = (v) => (v === '' || v === null || v === undefined ? null : Number(v))
  function pick(r) {
    msg = { ok: '', err: '' }
    if (!r) { selId = ''; form = { id: '', nama: '', izin: [], diskon: '', batalHariSama: false, batalMilikSendiri: false, perangkat: [], jamMulai: '', jamSelesai: '', bawaan: false }; return }
    selId = r.id
    const k = r.kebijakan || {}
    form = { id: r.id, nama: r.name, izin: [...r.izin], diskon: k.diskonMaksPersen ?? '', batalHariSama: !!k.batalHariSama, batalMilikSendiri: !!k.batalMilikSendiri,
      perangkat: [...(k.perangkat || [])], jamMulai: k.jamMulai ?? '', jamSelesai: k.jamSelesai ?? '', bawaan: r.bawaan, akun: r.akun }
  }
  const toggle = (list, v) => (list.includes(v) ? list.filter((x) => x !== v) : [...list, v])
  async function save(e) {
    e.preventDefault(); msg = { ok: '', err: '' }; busy = true
    const kebijakan = { batalHariSama: form.batalHariSama, batalMilikSendiri: form.batalMilikSendiri, perangkat: form.perangkat }
    if (num(form.diskon) !== null) kebijakan.diskonMaksPersen = num(form.diskon)
    if (num(form.jamMulai) !== null) kebijakan.jamMulai = num(form.jamMulai)
    if (num(form.jamSelesai) !== null) kebijakan.jamSelesai = num(form.jamSelesai)
    try { const r = await post('peran', { id: form.id, nama: form.nama, izin: form.izin, kebijakan }); selId = r.id; msg.ok = r.message; await load() }
    catch (err) { msg.err = err.message } finally { busy = false }
  }
  async function remove() {
    busy = true
    try { await post(`peran/${encodeURIComponent(form.id)}/hapus`); selId = ''; await load() }
    catch (err) { msg.err = err.message } finally { busy = false }
  }
</script>

{#if !data}<Status {error} onretry={load} rows={3} />
{:else}
<div class="two">
  <section class="card roles" aria-label="Daftar peran">
    {#each data.roles as r (r.id)}
      <button class="role" aria-current={selId === r.id} onclick={() => pick(r)}>
        <span class="tx"><b>{r.name}</b><small>{r.izin.length} izin · {r.akun} akun</small></span>
        {#if r.bawaan}<span class="badge">Bawaan</span>{/if}
      </button>
    {/each}
    <button class="btn text add" onclick={() => pick(null)}><Icon name="add" size={20} />Peran baru</button>
  </section>

  {#if form}
  <form class="card card-pad" onsubmit={save} novalidate aria-labelledby="h-peran">
    <div class="card-head"><h2 id="h-peran">{form.id ? form.nama : 'Peran baru'}</h2></div>
    <label class="lbl" for="p-n">Nama peran</label>
    <div class="field"><input id="p-n" autocomplete="off" bind:value={form.nama} placeholder="mis. Kasir malam" /></div>

    <fieldset>
      <legend>Boleh melakukan</legend>
      {#each data.izin as p}
        <label class="check"><input type="checkbox" checked={form.izin.includes(p.id)} onchange={() => (form.izin = toggle(form.izin, p.id))} /><span>{p.label}</span></label>
      {/each}
    </fieldset>

    <fieldset>
      <legend>Batasan</legend>
      <div class="grid2">
        <label class="lbl" for="p-d">Diskon paling besar (%)<span class="muted">kosong = tanpa batas</span></label>
        <div class="field small"><input id="p-d" type="number" min="0" max="100" inputmode="numeric" bind:value={form.diskon} /></div>
      </div>
      <label class="check"><input type="checkbox" bind:checked={form.batalHariSama} /><span>Batal nota hanya pada hari yang sama</span></label>
      <label class="check"><input type="checkbox" bind:checked={form.batalMilikSendiri} /><span>Batal nota hanya untuk nota buatan sendiri</span></label>
      <p class="lbl">Jam kerja (WIB)<span class="muted">kosong = kapan saja</span></p>
      <div class="hours">
        <div class="field small"><input aria-label="Jam mulai" type="number" min="0" max="24" placeholder="8" bind:value={form.jamMulai} /></div>
        <span>sampai</span>
        <div class="field small"><input aria-label="Jam selesai" type="number" min="0" max="24" placeholder="21" bind:value={form.jamSelesai} /></div>
      </div>
      {#if data.perangkat.length}
        <p class="lbl">Hanya di HP ini<span class="muted">tidak dipilih = semua HP</span></p>
        {#each data.perangkat as d}
          <label class="check"><input type="checkbox" checked={form.perangkat.includes(d.id)} onchange={() => (form.perangkat = toggle(form.perangkat, d.id))} /><span>{d.name}</span></label>
        {/each}
      {/if}
    </fieldset>

    {#if msg.err}<p class="msg err" role="alert">{msg.err}</p>{/if}
    {#if msg.ok}<p class="msg ok" role="status">{msg.ok}</p>{/if}
    <div class="foot">
      {#if form.id && !form.bawaan && !form.akun}<button type="button" class="btn text danger-t" disabled={busy} onclick={remove}>Hapus peran</button>{/if}
      <button class="btn filled" type="submit" disabled={busy}>{busy ? 'Menyimpan…' : 'Simpan peran'}</button>
    </div>
    <p class="muted t-body-s">Perubahan berlaku di HP saat HP tersambung ke server. Tindakan yang dibuat saat offline tetap dicek dengan aturan ini ketika dikirim.</p>
  </form>
  {/if}
</div>
{/if}

<style>
  .two { display: grid; grid-template-columns: minmax(240px, 1fr) minmax(0, 2fr); gap: var(--s4); align-items: start }
  .roles { padding: var(--s2) }
  .role { width: 100%; display: flex; align-items: center; gap: var(--s3); padding: var(--s3); border: 0; background: none; border-radius: var(--r-m); text-align: left; font: inherit; color: inherit; cursor: pointer; min-height: 56px }
  .role:hover { background: color-mix(in srgb, var(--on-surface) 6%, transparent) }
  .role[aria-current="true"] { background: var(--secondary-container); color: var(--on-secondary-container) }
  .tx { flex: 1; display: flex; flex-direction: column } .tx b { font-weight: 500 } .tx small { font-size: 12px; color: var(--on-surface-variant) }
  .add { margin: var(--s1) var(--s2) var(--s2) }
  fieldset { border: 0; padding: 0; margin: var(--s4) 0 0; display: grid; gap: 2px }
  legend { font-weight: 600; margin-bottom: var(--s2) }
  .check { display: flex; gap: var(--s3); align-items: center; min-height: 40px; cursor: pointer }
  .check input { width: 18px; height: 18px; accent-color: var(--primary); flex: none }
  .lbl { display: flex; flex-direction: column; font-size: 13px; font-weight: 500; margin: var(--s2) 0 6px }
  .lbl .muted { font-weight: 400; font-size: 12px }
  .field.small { max-width: 120px }
  .hours { display: flex; align-items: center; gap: var(--s2) }
  .grid2 { display: grid; grid-template-columns: 1fr auto; align-items: center; gap: var(--s3) }
  .foot { display: flex; justify-content: flex-end; gap: var(--s2); margin: var(--s4) 0 var(--s3) }
  .danger-t { color: var(--danger) }
  .msg { margin: var(--s3) 0 0; padding: var(--s3); border-radius: var(--r-m); font-size: 14px }
  .msg.err { background: var(--danger-c); color: var(--on-danger-c) } .msg.ok { background: var(--success-c); color: var(--on-success-c) }
  @media (max-width: 899px) { .two { grid-template-columns: minmax(0, 1fr) } }
</style>
