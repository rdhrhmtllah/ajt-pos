# Product

<!-- impeccable:product-schema 1 -->

## Platform

adaptive

The cashier app is native Android (Jetpack Compose, Material 3). The owner's web admin is a web surface that must feel like the same product on laptop, tablet, and phone.

## Users

- **Pemilik toko (Tuan)**: owner of AJT Elektronik, Lubuklinggau. Opens the web admin on laptop, tablet, and phone about equally often (confirmed 2026-12-23), to watch the shop from anywhere: sales and gross profit, stock that must be bought, repairs that are stuck, monthly reports.
- **Petugas kasir** (e.g. Rina, Dedi) and **teknisi** work in the Android app at the counter; they do not use the web admin.

## Product Purpose

AJT POS records sales, stock, and repair tickets on the shop's Android phone/tablet, offline-first. Each change is sent to the central server (Rust + Postgres on elasticlabs, tailnet-only). The web admin lets the owner see everything the shop recorded, accurately and quickly, without being at the counter. Success: the owner knows today's sales and profit, what to restock, and which repair needs a call, within seconds, on any device.

## Positioning

One shop's own data, recorded at the counter and mirrored live: the web admin shows exactly what the cashier app recorded (same formulas for stock, reserved parts, and gross profit), not an estimate.

## Operating Context

- Web admin is **read-only** (confirmed 2026-12-23). Sales, stock, and repairs are entered only in the Android app. The web may manage web users, paired devices (pairing code, revoke), and view the activity log.
- Money in whole rupiah (Rp, dot thousands). Quantities may be decimal for metre units. Time zone WIB.
- Repair stages: Diterima, Dikerjakan, Menunggu persetujuan, Siap diambil, Sudah diambil.
- Sales do not record the buyer; customer data comes only from repair tickets (name, phone, address).

## Capabilities and Constraints

- Server: Rust (axum) + Postgres 17 Alpine, served at https://elasticlabs.tail106db0.ts.net:8450 (tailnet only). Session login, CSRF, no public exposure.
- Not yet recorded by the app (do not present as real data): technician per ticket (to verify), purchase pack size and supplier per product, buyer per sale.
- Production web builds run on the owner's laptop via Orca, not on the server.

## Brand Commitments

- Must follow the AJT POS app's design system and tokens (owner's explicit requirement): Material 3 colour scheme in the AJT shop banner's teal family (decided 2026-12-25): brand #0B9C8F, primary #00796D for actions and text (light) / #8EE3DC (dark), white surfaces, near-black text; the banner's yellow/orange is not an app colour, tone colours for success/warning/danger/info, shapes 6/10/12/16/28 dp, M3 type scale with tabular figures. Default theme Terang, with Gelap available.
- Indonesian UI copy, plain words used in the shop.

## Evidence on Hand

- The web admin shows real data from the server mirror tables (no sample data in the app code). Synthetic data exists only in tests/seed_demo.py for the demo/test databases.

## Product Principles

1. Same truth as the counter: every number matches the app's own formula.
2. Answer the owner's question first: sales and profit, what to buy, which repair to chase.
3. One component vocabulary across laptop, tablet, and phone; layout adapts, meaning does not.
4. Read-only and calm: no decoration that competes with the numbers.

## Accessibility & Inclusion

Readable on a phone outdoors: body text at least 14px, contrast at least 4.5:1, touch targets at least 44px.
