<script>
  import { rp, rpShort } from './data.js'
  let { points, current = -1, unitLabel = '' } = $props()
  let active = $state(-1)
  const max = $derived(Math.max(1, ...points.map((p) => p.value)))
  // Garis bantu di angka bulat yang enak dibaca
  const step = $derived.by(() => {
    const raw = max / 3, mag = 10 ** Math.floor(Math.log10(raw))
    return [1, 2, 2.5, 5, 10].map((f) => f * mag).find((s) => s >= raw)
  })
  const top = $derived(step * Math.ceil(max / step))
  const shown = $derived(active >= 0 ? active : current)
  const sel = $derived(points[shown])
</script>

<div class="chart" role="group" aria-label="Grafik penjualan">
  <div class="readout" aria-live="polite">
    {#if sel}
      <span class="when">{sel.title}</span>
      <span class="v">{rp(sel.value)}</span>
      <span class="p">laba {rp(sel.profit)}</span>
    {/if}
  </div>
  <div class="plot">
    {#each [1, 2, 3] as i}
      {#if step * i <= top}
        <div class="grid" style="bottom:{(step * i / top) * 100}%"><span>{rpShort(step * i)}</span></div>
      {/if}
    {/each}
    <div class="cols" style="--n:{points.length}">
      {#each points as p, i (p.label)}
        <button
          class="col" class:now={i === current} class:on={i === shown} class:empty={!p.value}
          onpointerenter={() => (active = i)} onpointerleave={() => (active = -1)}
          onfocus={() => (active = i)} onblur={() => (active = -1)}
          aria-label="{p.title}: {rp(p.value)}"
        >
          <span class="bar" style="height:{(p.value / top) * 100}%">
            <span class="profit" style="height:{p.value ? (p.profit / p.value) * 100 : 0}%"></span>
          </span>
        </button>
      {/each}
    </div>
  </div>
  <div class="axis" style="--n:{points.length}">
    {#each points as p, i (p.label)}<span class:show={p.tick || i === current}>{p.tick || p.label}</span>{/each}
  </div>
  <p class="legend"><i class="k s"></i>penjualan <i class="k l"></i>laba kotor {unitLabel}</p>
</div>

<style>
  .chart { display: grid; gap: 6px }
  .readout { display: flex; align-items: baseline; gap: 10px; flex-wrap: wrap; min-height: 26px; font-variant-numeric: tabular-nums }
  .when { font-size: 13px; color: var(--muted); min-width: 7ch }
  .v { font-weight: 650; font-size: 17px }
  .p { font-size: 13px; color: var(--ok) }
  .plot { position: relative; height: 190px; margin-right: 52px }
  .grid { position: absolute; left: 0; right: -52px; border-top: 1px dashed var(--olv); }
  .grid span { position: absolute; right: 0; top: -9px; font-size: 11px; color: var(--muted); background: var(--surf); padding-left: 6px; font-variant-numeric: tabular-nums }
  .cols { position: absolute; inset: 0; display: grid; grid-template-columns: repeat(var(--n), minmax(0, 1fr)); align-items: end; gap: clamp(2px, 0.8vw, 8px) }
  .col { all: unset; height: 100%; display: flex; align-items: flex-end; cursor: pointer; border-radius: 6px }
  .col:focus-visible { outline: 2px solid var(--pri); outline-offset: 2px }
  .bar { width: 100%; min-height: 2px; background: var(--pc); border-radius: 6px 6px 2px 2px; display: flex; align-items: flex-end; overflow: hidden;
    transition: height .55s cubic-bezier(.2,.8,.2,1), background .2s }
  .profit { width: 100%; background: color-mix(in oklab, var(--pri) 55%, var(--pc)); transition: height .55s cubic-bezier(.2,.8,.2,1) }
  .col.now .bar { background: color-mix(in oklab, var(--pri) 30%, var(--pc)) }
  .col.now .profit, .col.on .profit { background: var(--pri) }
  .col.on .bar { background: color-mix(in oklab, var(--pri) 30%, var(--pc)) }
  .col.empty .bar { background: var(--olv) }
  .axis { display: grid; grid-template-columns: repeat(var(--n), minmax(0, 1fr)); gap: clamp(2px, 0.8vw, 8px); margin-right: 52px; font-size: 11px; color: var(--muted); font-variant-numeric: tabular-nums }
  .axis span { text-align: center; visibility: hidden; white-space: nowrap; overflow: visible }
  .axis span.show { visibility: visible }
  .legend { margin: 4px 0 0; font-size: 12px; color: var(--muted); display: flex; align-items: center; gap: 6px }
  .k { display: inline-block; width: 10px; height: 10px; border-radius: 3px }
  .k.s { background: var(--pc) } .k.l { background: var(--pri); margin-left: 10px }
  @media (prefers-reduced-motion: reduce) { .bar, .profit { transition: none } }
</style>
