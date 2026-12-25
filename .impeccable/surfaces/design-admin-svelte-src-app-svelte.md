---
version: 1
slug: "design-admin-svelte-src-app-svelte"
primary_target: "design/admin-svelte/src/App.svelte"
related_targets: []
---

Scope: AJT POS web admin (owner, read-only), 7 routes: Ringkasan, Transaksi, Stok, Servis, Pelanggan, Laporan, Pengaturan. Mode: Operate.
Audience/job: the owner checks sales and profit, restock needs, stuck repairs, monthly report; laptop, tablet, and phone equally.
Constraints: app design system pinned (M3 teal from the shop banner: brand #0B9C8F, primary #00796D, tone colours, shapes 6/10/12/16/28, M3 type scale, system Roboto stack, tabular figures); synthetic data labelled.

## Direction contract
THESIS: The counter, mirrored. One calm Material 3 workspace that answers "how is the shop doing and what needs me" before anything else; refuses the dashboard of giant hero numbers and decorative cards.
OWN-WORLD: AJT app tokens exactly: surface white on #F4F8F7, outlineVariant hairlines instead of shadows, teal only for selection and actions, tone containers (success/warning/danger/info) for state, 16px cards, pill buttons and segmented controls, Roboto with tabular figures.
STORY: The owner opens it, reads today's numbers against last week, sees an attention queue (habis, menipis, servis lama, pembatalan), taps one to land on the filtered page and its detail sheet.
FIRST VIEWPORT: Expanded: nav drawer left; title row with period segmented control; four compact stat tiles; chart (2/3) beside "Perlu perhatian" (1/3). Phone: top bar, 2x2 stats, attention list, chart; bottom navigation.
FORM: Material 3 adaptive layout (drawer / rail / bottom bar by window class), one detail-sheet pattern (side sheet >=840px, bottom sheet on phone), data lists that become two-line rows on phone; position 1 of own list. seed: none (unavailable)
FINISH: unreviewed and undocumented is unfinished; this build ends with the finish review, the verdict, DESIGN.md, and every shipping raster carrying its provenance
