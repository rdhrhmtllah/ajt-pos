<script>
  import { STAGES, tickets, rp } from './data.js'
  let pick = $state('')
  const tone = (d) => (d >= 7 ? 'old' : d >= 3 ? 'aging' : 'new')
  // Kapan sebuah tiket perlu ditindak, dan tindakannya
  const action = (t) =>
    t.stage === 'READY' && t.age >= 3 ? { verb: 'Hubungi', why: `Siap diambil ${t.age} hari, belum dijemput` }
    : t.stage === 'WAITING' && t.age >= 2 ? { verb: 'Tanya persetujuan', why: `Harga ${rp(t.price)} belum dijawab ${t.age} hari` }
    : t.stage === 'WORKING' && t.age >= 5 ? { verb: 'Cek teknisi', why: `Dikerjakan ${t.age} hari, belum ada harga` }
    : t.stage === 'RECEIVED' && t.age >= 2 ? { verb: 'Mulai kerjakan', why: `Menunggu dikerjakan ${t.age} hari` }
    : null
  const flagged = tickets.filter(action).sort((a, b) => b.age - a.age)
  const rows = $derived(pick ? tickets.filter((t) => t.stage === pick).sort((a, b) => b.age - a.age) : flagged)
  const label = (k) => STAGES.find((s) => s.key === k).label
</script>

<div class="head">
  <h2 id="judul-servis">Servis berjalan</h2>
  <span class="muted">{tickets.length} perangkat di toko, <b class="flag">{flagged.length} perlu ditindak</b></span>
</div>

<div class="track" role="tablist" aria-label="Tahap servis">
  {#each STAGES as s, i}
    {@const list = tickets.filter((t) => t.stage === s.key)}
    <button role="tab" class="step {s.key}" class:on={pick === s.key} aria-selected={pick === s.key}
      onclick={() => (pick = pick === s.key ? '' : s.key)}>
      <span class="node" aria-hidden="true">{i + 1}</span>
      <span class="n">{list.length}</span>
      <span class="lbl">{s.label}</span>
      <span class="ticks" aria-label="umur tiket: {list.map((t) => t.age + ' hari').join(', ')}">
        {#each list.toSorted((a, b) => b.age - a.age) as t (t.id)}<i class={tone(t.age)} title="{t.customer} · {t.age} hari"></i>{/each}
      </span>
    </button>
  {/each}
</div>
<p class="key"><i class="new"></i>di bawah 3 hari <i class="aging"></i>3–6 hari <i class="old"></i>7 hari atau lebih</p>

<div class="list-head">
  <h3>{pick ? label(pick) : 'Perlu ditindak'}</h3>
  {#if pick}<button class="ghost" onclick={() => (pick = '')}>Tampilkan yang perlu ditindak</button>{/if}
</div>
<ul class="rows">
  {#each rows as t (t.id)}
    {@const a = action(t)}
    <li>
      <span class="age {tone(t.age)}"><b>{t.age}</b>hari</span>
      <div class="who">
        <span><b>{t.customer}</b> · {t.device}</span>
        <small>{a ? a.why : label(t.stage) + (t.price ? ` · ${rp(t.price)}` : '')}</small>
      </div>
      {#if a}<a class="act" href="#servis/{t.id}" title={t.phone}>{a.verb}</a>{/if}
    </li>
  {:else}
    <li class="empty">Tidak ada tiket di tahap ini.</li>
  {/each}
</ul>

<style>
  .flag { color: var(--bad); font-weight: 600 }
  .track { position: relative; display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 8px; margin-top: 16px }
  .track::before { content: ''; position: absolute; left: 12.5%; right: 12.5%; top: 15px; height: 2px; background: var(--olv) }
  .step { all: unset; position: relative; display: flex; flex-direction: column; align-items: center; text-align: center; gap: 2px; padding: 0 4px 12px; border-radius: 16px; cursor: pointer; transition: background .2s }
  .step:hover { background: var(--bg) }
  .step.on { background: var(--sec) }
  .step:focus-visible { outline: 2px solid var(--pri); outline-offset: 2px }
  .node { width: 30px; height: 30px; border-radius: 50%; display: grid; place-items: center; font-size: 12px; font-weight: 700; background: var(--surf); border: 2px solid var(--olv); color: var(--muted); margin-bottom: 6px; position: relative }
  .step.on .node { background: var(--pri); border-color: var(--pri); color: var(--onpri) }
  .RECEIVED .node { border-color: var(--ol, #8A90A8) } .WORKING .node { border-color: var(--info) } .WAITING .node { border-color: var(--warn) } .READY .node { border-color: var(--ok) }
  .n { font-size: 30px; font-weight: 760; line-height: 1; letter-spacing: -.02em }
  .lbl { font-size: 12.5px; font-weight: 600; color: var(--muted); line-height: 1.25; min-height: 2.5em; display: flex; align-items: flex-start }
  .ticks { display: flex; flex-wrap: wrap; justify-content: center; gap: 3px; margin-top: 4px; max-width: 120px }
  .ticks i, .key i { display: inline-block; width: 9px; height: 16px; border-radius: 3px }
  .new { background: var(--olv) } .aging { background: var(--warn) } .old { background: var(--bad) }
  .key { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; font-size: 12px; color: var(--muted); margin: 8px 0 0; justify-content: center }
  .key i { width: 8px; height: 12px; margin-left: 8px }
  .list-head { display: flex; align-items: baseline; justify-content: space-between; margin-top: 18px }
  .list-head h3 { margin: 0 0 4px }
  .ghost { border: 0; background: none; color: var(--pri); font-size: 13px; font-weight: 550; cursor: pointer }
  .rows { list-style: none; margin: 0; padding: 0 }
  .rows li { display: grid; grid-template-columns: 48px minmax(0, 1fr) auto; gap: 12px; align-items: center; padding: 10px 0 }
  .rows li + li { border-top: 1px solid var(--olv) }
  .age { display: flex; flex-direction: column; align-items: center; justify-content: center; height: 46px; border-radius: 12px; font-size: 10.5px; color: var(--muted); background: var(--bg); line-height: 1.1 }
  .age b { font-size: 18px; color: var(--text) }
  .age.aging { background: var(--warnc) } .age.aging b { color: var(--warn) }
  .age.old { background: var(--badc) } .age.old b { color: var(--bad) }
  .who { display: flex; flex-direction: column; min-width: 0; font-size: 14px }
  .who small { color: var(--muted); font-size: 12.5px }
  .act { white-space: nowrap; font-size: 13px; font-weight: 600; padding: 7px 14px; border-radius: 999px; background: var(--pc); color: var(--onpc) }
  .act:hover { background: var(--pri); color: var(--onpri) }
  .empty { color: var(--muted); font-size: 14px; display: block !important }
  @media (max-width: 700px) {
    .track { gap: 2px } .n { font-size: 24px } .lbl { font-size: 11.5px }
    .rows li { grid-template-columns: 44px minmax(0, 1fr) } .act { grid-column: 2; justify-self: start }
  }
</style>
