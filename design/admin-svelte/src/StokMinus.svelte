<script>
  // Stok minus: penjualan saat HP offline diterima walau barangnya ternyata sudah habis (terjual di HP lain).
  // Pemilik mengecek fisik barang, mencatat koreksi/stok masuk di HP bila perlu, lalu menandai selesai di sini.
  import Status from './Status.svelte'
  import { get, post } from './api.js'
  import { when } from './fmt.js'
  let { version, now } = $props()

  let data = $state(null)
  let error = $state('')
  const load = async () => { try { data = await get('stok-minus'); error = '' } catch (e) { if (!data) error = e.message } }
  $effect(() => { void version; load() })
  let note = $state({})
  let busy = $state(0)
  async function done(f) {
    busy = f.id
    try { await post(`stok-minus/${f.id}/selesai`, { catatan: note[f.id] || '' }); await load() }
    catch (e) { error = e.message } finally { busy = 0 }
  }
  const open = $derived((data?.flags ?? []).filter((f) => !f.resolved_at))
  const closed = $derived((data?.flags ?? []).filter((f) => f.resolved_at))
  const qty = (n) => (Math.abs(n) / 100).toLocaleString('id-ID', { maximumFractionDigits: 2 })
</script>

{#if !data}<Status {error} onretry={load} rows={3} />
{:else}
<p class="muted lead">Penjualan dari HP yang sedang offline tetap diterima walau stoknya ternyata sudah habis. Cek barangnya, catat koreksi stok di aplikasi bila perlu, lalu tandai selesai.</p>
{#if error}<p class="msg err">{error}</p>{/if}
<section class="card dl list" aria-label="Stok minus yang belum selesai">
  <div class="dl-head"><span>Barang</span><span>Nota</span><span class="r">Kurang</span><span class="r"></span></div>
  {#each open as f (f.id)}
    <div class="dl-row">
      <span class="m-main"><span class="strong">{f.barang}</span><small>{f.hp} · {f.akun} · {when(f.created_at, now)}</small></span>
      <span class="m-sub">{f.nota || '—'}{#if f.sementara}<small>sementara {f.sementara}</small>{/if}</span>
      <span class="r m-num"><b class="tone-danger">{qty(f.tersedia)}</b><small>sekarang {f.tersediaSekarang < 0 ? `kurang ${qty(f.tersediaSekarang)}` : 'aman'}</small></span>
      <span class="r act">
        {#if data.bisaKelola}
          <div class="field small"><input aria-label="Catatan" placeholder="Catatan (opsional)" bind:value={note[f.id]} /></div>
          <button class="btn tonal" disabled={busy === f.id} onclick={() => done(f)}>Tandai selesai</button>
        {/if}
      </span>
    </div>
  {:else}
    <div class="dl-empty"><b>Tidak ada stok minus</b>Semua penjualan offline cocok dengan stok di server.</div>
  {/each}
</section>
{#if closed.length}
  <h3 class="sub">Sudah diselesaikan</h3>
  <section class="card dl list" aria-label="Stok minus yang sudah selesai">
    {#each closed as f (f.id)}
      <div class="dl-row off">
        <span class="m-main"><span>{f.barang}</span><small>{f.nota} · selesai {when(f.resolved_at, now)} oleh {f.resolved_by}{f.catatan ? ` · ${f.catatan}` : ''}</small></span>
        <span class="m-sub"></span><span class="r m-num">{qty(f.tersedia)}</span><span></span>
      </div>
    {/each}
  </section>
{/if}
{/if}

<style>
  .lead { max-width: 75ch; margin-bottom: var(--s4) }
  .list { --cols: minmax(0, 1fr) 160px 120px 300px }
  .m-sub small, .m-num small { display: block; font-size: 12px; color: var(--on-surface-variant) }
  .act { display: flex; gap: var(--s2); justify-content: flex-end; align-items: center }
  .field.small { max-width: 160px }
  .off { opacity: .7 }
  .sub { margin: var(--s5) 0 var(--s2); font-size: 16px; font-weight: 600 }
  .strong { font-weight: 500 }
  .msg { margin-bottom: var(--s3); padding: var(--s3); border-radius: var(--r-m); background: var(--danger-c); color: var(--on-danger-c) }
</style>
