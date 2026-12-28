<script>
  // Barang servis yang menunggu diambil: siapa yang perlu dikabari dan berapa lama barangnya tertahan.
  // Pesan dikirim dari WhatsApp orang yang menekan tombol; server hanya mencatat setelah dikonfirmasi terkirim.
  import { untrack } from 'svelte'
  import Icon from './Icon.svelte'
  import { get, post } from './api.js'
  import { rp, when } from './fmt.js'
  let { version, now, onopen, onsent } = $props()

  let items = $state(null)
  let error = $state('')
  let filter = $state('kabar')
  let opened = $state({}) // tiket yang WhatsApp-nya sudah dibuka, menunggu jawaban "sudah terkirim?"
  let busy = $state('')
  let all = $state(false)
  const SHORT = 5
  async function load() {
    try { items = (await get('kabar')).items; error = '' } catch (e) { error = e.message }
  }
  $effect(() => { void version; untrack(load) })

  const FILTERS = [['kabar', 'Perlu dikabari', (x) => x.jenis], ['7', '7 hari atau lebih', (x) => x.hari >= 7], ['30', '30 hari atau lebih', (x) => x.hari >= 30], ['semua', 'Semua', () => true]]
  const list = $derived((items ?? []).filter(FILTERS.find((f) => f[0] === filter)[2]))
  const link = (x) => `https://wa.me/${x.wa}?text=${encodeURIComponent(x.teks)}`
  async function sent(x) {
    busy = x.ticket.id
    try { await post(`servis/${encodeURIComponent(x.ticket.id)}/kabar`); delete opened[x.ticket.id]; await load(); onsent?.() }
    catch (e) { error = e.message } finally { busy = '' }
  }
</script>

{#if items?.length || error}
<section class="card card-pad kabar" aria-labelledby="h-kabar">
  <h2 class="section-title" id="h-kabar">Menunggu diambil pelanggan</h2>
  {#if error}<p class="err" role="alert">{error}</p>{/if}
  {#if items?.length}
  <div class="chips" role="group" aria-label="Lama menunggu">
    {#each FILTERS as [k, label, fn]}<button class="chip" aria-pressed={filter === k} onclick={() => (filter = k)}>{#if filter === k}<Icon name="check" size={18} />{/if}{label}{' '}<span class="n">{items.filter(fn).length}</span></button>{/each}
  </div>
  <ul>
    {#each all ? list : list.slice(0, SHORT) as x (x.ticket.id)}
      {@const t = x.ticket}
      <li>
        <button class="who" onclick={() => onopen(t)}>
          <b>{t.device || 'Perangkat'}, {t.customer}</b>
          <small>{t.number} · {t.cancelled ? 'servis batal' : t.price ? rp(Math.max(0, t.price - t.dp)) + (t.dp ? ' sisa bayar' : '') : 'gratis'} · siap {x.hari ? `${x.hari} hari lalu` : 'hari ini'}</small>
          <small>{x.terakhir ? `Terakhir dikabari ${when(x.terakhir, now)}` : 'Belum pernah dikabari'}</small>
        </button>
        {#if opened[t.id]}
          <span class="act"><span class="ask">Pesan sudah terkirim?</span>
            <button class="btn filled" disabled={busy === t.id} onclick={() => sent(x)}>Sudah</button>
            <button class="btn" onclick={() => delete opened[t.id]}>Belum</button></span>
        {:else if x.wa}
          <a class="btn {x.jenis ? 'tonal' : ''}" href={link(x)} target="_blank" rel="noopener noreferrer" onclick={() => (opened[t.id] = true)}><Icon name="chat" />{x.jenis ? 'Kirim WhatsApp' : 'Kirim lagi'}</a>
        {:else}<span class="act"><small class="muted">Bukan nomor WhatsApp: {t.phone || 'kosong'}</small>
          {#if x.jenis}<button class="btn tonal" disabled={busy === t.id} onclick={() => sent(x)}>Sudah dikabari</button>{/if}</span>{/if}
      </li>
    {:else}<li class="muted none">{filter === 'kabar' ? 'Semua pelanggan sudah dikabari.' : 'Tidak ada barang selama itu.'}</li>{/each}
  </ul>
  {#if list.length > SHORT}<button class="btn" onclick={() => (all = !all)}>{all ? 'Ringkas' : `Tampilkan semua (${list.length})`}</button>{/if}
  {/if}
</section>
{/if}

<style>
  .kabar { margin-bottom: var(--s4) }
  .section-title { margin-top: 0 }
  .chips { margin: var(--s2) 0 var(--s2) }
  li { display: flex; align-items: center; justify-content: space-between; gap: var(--s3); padding: var(--s2) 0; border-top: 1px solid var(--outline-variant) }
  li.none { padding: var(--s3) 0 }
  .who { display: flex; flex-direction: column; justify-content: center; flex: 1; min-width: 0; min-height: 44px; text-align: left; cursor: pointer; background: none; border: 0; padding: 0; color: inherit; font: inherit }
  .who b { font-weight: 500 } .who:hover b { color: var(--primary) } .who small { font-size: 12px; line-height: 16px; color: var(--on-surface-variant) }
  .act { display: flex; align-items: center; gap: var(--s2) } .ask { font-size: 13px }
  .err { color: var(--danger) }
  @media (max-width: 599px) { li { flex-direction: column; align-items: stretch } li.none { align-items: flex-start } .act { flex-wrap: wrap } .ask { flex-basis: 100% } .act .btn { flex: 1 } }
</style>
