<script>
  import { rp, rpShort } from './data.js'
  let { points, current = -1, height = 220 } = $props()
  let active = $state(-1)
  const max = $derived(Math.max(1, ...points.map((p) => p.value)))
  const step = $derived.by(() => {
    const raw = max / 3, mag = 10 ** Math.floor(Math.log10(raw))
    return [1, 2, 2.5, 5, 10].map((f) => f * mag).find((s) => s >= raw)
  })
  const top = $derived(step * Math.ceil(max / step))
  const peak = $derived(points.reduce((b, p, i) => (p.value > points[b].value ? i : b), 0))
  const shown = $derived(active >= 0 ? active : peak)
  const sel = $derived(points[shown])
</script>

<div class="chart">
  <div class="readout" aria-live="polite">
    {#if sel}<span class="when">{active >= 0 ? sel.title : `Tertinggi: ${sel.title}`}</span><b>{rp(sel.value)}</b><span class="p">laba {rp(sel.profit)}</span>{/if}
    <span class="legend"><i class="k s"></i>Penjualan<i class="k l"></i>Laba kotor</span>
  </div>
  <div class="plot" style="height:{height}px">
    {#each [0, 1, 2, 3] as i}{#if step * i <= top}<div class="grid" style="bottom:{(step * i / top) * 100}%"><span>{i ? rpShort(step * i) : '0'}</span></div>{/if}{/each}
    <div class="cols" style="--n:{points.length}">
      {#each points as p, i (p.label)}
        <button class="col" class:future={p.future} disabled={p.future} class:now={i === current} class:on={i === shown && active >= 0}
          onpointerenter={() => (active = i)} onpointerleave={() => (active = -1)} onfocus={() => (active = i)} onblur={() => (active = -1)}
          aria-label="{p.title}: penjualan {rp(p.value)}, laba {rp(p.profit)}">
          <span class="bar" style="height:{(p.value / top) * 100}%"><span class="profit" style="height:{p.value ? (p.profit / p.value) * 100 : 0}%"></span></span>
        </button>
      {/each}
    </div>
  </div>
  <div class="axis" style="--n:{points.length}">{#each points as p, i (p.label)}<span class:show={p.tick || i === current}>{p.tick || p.label}</span>{/each}</div>
</div>

<style>
  .chart { display: grid; gap: var(--s2) }
  .readout { display: flex; align-items: baseline; gap: var(--s3); flex-wrap: wrap; min-height: 24px; font-size: 14px }
  .when { color: var(--on-surface-variant); min-width: 9ch }
  .readout b { font-size: 16px; font-weight: 600 }
  .p { color: var(--success); font-size: 13px }
  .legend { margin-left: auto; display: flex; align-items: center; gap: 6px; font-size: 12px; color: var(--on-surface-variant) }
  .k { width: 10px; height: 10px; border-radius: 3px; display: inline-block } .k.s { background: var(--primary-container); border: 1px solid color-mix(in srgb, var(--primary) 25%, transparent) } .k.l { background: var(--primary); margin-left: 8px }
  .plot { position: relative; margin-left: 48px }
  .grid { position: absolute; left: 0; right: 0; border-top: 1px solid var(--outline-variant) }
  .grid span { position: absolute; right: calc(100% + 8px); top: -8px; font-size: 11px; line-height: 16px; color: var(--on-surface-variant); white-space: nowrap }
  .cols { position: absolute; inset: 0; display: grid; grid-template-columns: repeat(var(--n), minmax(0, 1fr)); align-items: end; gap: clamp(2px, .6vw, 8px) }
  .col { all: unset; height: 100%; display: flex; align-items: flex-end; cursor: pointer; border-radius: 4px }
  .col.future { cursor: default; background: repeating-linear-gradient(135deg, transparent 0 4px, color-mix(in srgb, var(--outline-variant) 60%, transparent) 4px 5px); border-radius: 4px 4px 0 0 }
  .col:focus-visible { outline: 2px solid var(--primary); outline-offset: 2px }
  .bar { width: 100%; min-height: 2px; background: var(--primary-container); border-radius: 4px 4px 0 0; display: flex; align-items: flex-end; overflow: hidden; transition: height .5s var(--ease), background var(--dur) var(--ease) }
  .profit { width: 100%; background: color-mix(in srgb, var(--primary) 70%, var(--primary-container)); transition: height .5s var(--ease) }
  .col.now .profit, .col.on .profit { background: var(--primary) }
  .col.now .bar, .col.on .bar { background: color-mix(in srgb, var(--primary) 22%, var(--primary-container)) }
  .axis { display: grid; grid-template-columns: repeat(var(--n), minmax(0, 1fr)); gap: clamp(2px, .6vw, 8px); margin-left: 48px; font-size: 11px; line-height: 16px; color: var(--on-surface-variant) }
  .axis span { text-align: center; visibility: hidden; white-space: nowrap }
  .axis span.show { visibility: visible }
</style>
