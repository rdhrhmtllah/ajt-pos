# Design system: AJT POS web admin

The web admin follows the Android app's Material 3 theme (`app/src/main/java/id/ajtelektronik/pos/AjtTheme.kt`).
The tokens live in `design/admin-svelte/src/tokens.css`, and their values must match AjtTheme.kt. If a colour changes in the app, change it here as well.

## Direction

**The counter, mirrored.** The admin is one calm Material 3 workspace. It first answers "how is the shop doing, and what needs me?"

It deliberately avoids:
- giant hero numbers;
- gradients;
- decorative cards.

Mode: Operate (read-only).

## Tokens

| Group | Tokens | Notes |
|---|---|---|
| Colour | Brand from the AJT shop banner (teal + white + black, not the banner's yellow/orange): `--brand #0B9C8F` (large areas, charts, meters only: white on it is 3.4:1), `--primary #00796D` (buttons, links, coloured text: white on it 5.3:1), `--primary-dark #005C53` (hover/pressed), `--primary-light #42BAB0`, `--primary-pale #C7E2DF` (= `--primary-container`), `--background #F4F8F7`, `--surface #fff`, `--text #101A19`, `--text-muted #475553`; plus `--secondary-container`, surface ladder `--sc-lowest…--sc-highest`, `--outline`, `--outline-variant`. Same names and values as `AjtBrand` in AjtTheme.kt | Dark values under `[data-theme="gelap"]` (primary #8EE3DC from the banner's pale teal) |
| State | `--success/-c`, `--warning/-c`, `--danger/-c`, `--info/-c`, `--neutral/-c` | Same as the app's `ToneColors` |
| Radius | `--r-xs 6`, `--r-s 10`, `--r-m 12`, `--r-l 16`, `--r-xl 28`, `--r-full` | Same as the app's M3 Shapes |
| Spacing | `--s1 4` … `--s6 32` | 4px base |
| Motion | `--ease cubic-bezier(.2,0,0,1)`, `--dur 200ms` | Reduced motion turns it off |
| Type | Roboto Variable (bundled), tabular figures | Scale follows the app: 24/32 headline, 20/28 title-l, 16/24 title-m, 14/20 body, 13/18 body-s, 12/16 label |

## Rules

- **Teal** (`--primary`) is used only for selection, actions and the profit series in charts; `--brand` (banner teal) for meters and large graphic areas, never small text. State is shown with tone containers.
- **Card elevation** comes from an `--outline-variant` hairline, not a shadow. Only floating layers (sheets, menus) carry `--elev-2`.
- **Icons** are Material filled SVG paths (`Icon.svelte`). No unicode or emoji glyphs.
- **Numbers**:
  - whole rupiah as `Rp1.234.567`;
  - percentages with an Indonesian decimal comma;
  - times as `14.20` (WIB).

## Adaptive layout

| Window | Navigation | Notes |
|---|---|---|
| ≥ 1200px | Navigation drawer (264px), with activity pill in the top bar | Multi-column dashboards |
| 600–1199px | Navigation rail (88px) | Single-column stacks; wide tables drop optional columns (`.c-opt`) |
| < 600px | Top app bar plus bottom navigation bar (4 tabs + "Lainnya" menu) | Tables become two-line rows (`.m-main`, `.m-sub`, `.m-num`, `.m-num2`) |

## Components (ui.css)

| Component | Description |
|---|---|
| `.card` | 16px radius with a hairline border |
| `.card-head` | Title row |
| `.btn` | Filled, tonal, outlined or text variants; pill shape, 40px high |
| `.icon-btn` | 40px |
| `.seg` | M3 segmented button (single choice: period, range) |
| `.chips` / `.chip` | M3 filter chips, with counts |
| `.field` | Outlined search or select, 48px high |
| `.badge` | Tone label, 6px radius |
| `.dl` | Data list: grid table via `--cols`, collapsing on phone. Clicking a row opens the detail sheet |
| `Sheet.svelte` | The single detail pattern: a side sheet at ≥ 840px, a bottom sheet below that. Closes with Esc or the scrim |
| `.facts` | Two-column key/value grid inside sheets |
| `.meter` | 4px progress bar using tone colours |

## Page vocabulary

Every page follows the same order: filter row (segmented control or chips, then search, then select), summary strip, data list, and a detail sheet. Ringkasan adds the attention queue, which links into the filtered pages (`#stok?f=habis`, `#servis/15`).
