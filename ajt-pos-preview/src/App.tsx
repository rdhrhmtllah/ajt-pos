import { useEffect, useRef, useState, type FormEvent, type ReactNode } from "react"
import { NumericFormat } from "react-number-format"
import {
  ArrowDownUp, ArrowRight, Box, Cable, ChevronRight, CircleDollarSign, ClipboardList,
  Lightbulb, LoaderCircle, Minus, Package, Plug, Plus, ReceiptText, Search, ShoppingBag, ShoppingCart, Trash2, Zap,
} from "lucide-react"

import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card"
import { Input } from "@/components/ui/input"
import { Label } from "@/components/ui/label"
import { Separator } from "@/components/ui/separator"
import { Sheet, SheetContent, SheetDescription, SheetHeader, SheetTitle } from "@/components/ui/sheet"
import { cn } from "@/lib/utils"

const pages = [
  ["Kasir", ShoppingCart], ["Stok", Package], ["Penjualan", ReceiptText], ["Aktivitas", ClipboardList],
] as const
type Page = (typeof pages)[number][0]

const initialProducts = [
  { id: 1, name: "Kabel NYM 2×1,5", sku: "KBL-015", category: "Kabel", unit: "m", price: 5000, cost: 3000, stock: 9750, min: 1000, icon: Cable },
  { id: 2, name: "Stopkontak 2 lubang", sku: "SKT-002", category: "Aksesori", unit: "pcs", price: 18000, cost: 11500, stock: 400, min: 500, icon: Plug },
  { id: 3, name: "Lampu LED 9 W", sku: "LMP-009", category: "Penerangan", unit: "pcs", price: 24000, cost: 16000, stock: 1200, min: 300, icon: Lightbulb },
  { id: 4, name: "Isolasi listrik hitam", sku: "ISO-001", category: "Aksesori", unit: "pcs", price: 7500, cost: 4250, stock: 1800, min: 300, icon: Box },
  { id: 5, name: "Kabel NYM 2×2,5", sku: "KBL-025", category: "Kabel", unit: "m", price: 8500, cost: 5600, stock: 6350, min: 1000, icon: Cable },
  { id: 6, name: "Kabel NYA 1,5 mm²", sku: "KBL-115", category: "Kabel", unit: "m", price: 3500, cost: 2200, stock: 8400, min: 1200, icon: Cable },
  { id: 7, name: "Lampu LED 12 W", sku: "LMP-012", category: "Penerangan", unit: "pcs", price: 32000, cost: 22000, stock: 900, min: 300, icon: Lightbulb },
  { id: 8, name: "Sakelar tunggal", sku: "SKL-001", category: "Aksesori", unit: "pcs", price: 12000, cost: 7500, stock: 1600, min: 500, icon: Plug },
  { id: 9, name: "Steker siku", sku: "STK-001", category: "Aksesori", unit: "pcs", price: 10500, cost: 6500, stock: 1100, min: 300, icon: Plug },
  { id: 10, name: "Fitting plafon E27", sku: "FTG-027", category: "Penerangan", unit: "pcs", price: 9500, cost: 5800, stock: 800, min: 300, icon: Lightbulb },
  { id: 11, name: "Kabel serabut 2×0,75", sku: "KBL-075", category: "Kabel", unit: "m", price: 4200, cost: 2700, stock: 3200, min: 800, icon: Cable },
  { id: 12, name: "Klem kabel 8 mm", sku: "KLM-008", category: "Aksesori", unit: "pcs", price: 1000, cost: 500, stock: 5500, min: 1000, icon: Box },
  { id: 13, name: "Lampu LED 5 W", sku: "LMP-005", category: "Penerangan", unit: "pcs", price: 18000, cost: 10500, stock: 1400, min: 400, icon: Lightbulb },
  { id: 14, name: "Terminal listrik 4 lubang", sku: "TRM-004", category: "Aksesori", unit: "pcs", price: 38000, cost: 26500, stock: 600, min: 200, icon: Plug },
  { id: 15, name: "Kabel antena RG6", sku: "KBL-RG6", category: "Kabel", unit: "m", price: 6500, cost: 4200, stock: 2500, min: 700, icon: Cable },
  { id: 16, name: "Downlight LED 6 W", sku: "DWL-006", category: "Penerangan", unit: "pcs", price: 36000, cost: 24500, stock: 700, min: 200, icon: Lightbulb },
  { id: 17, name: "Pipa conduit 20 mm", sku: "PIP-020", category: "Aksesori", unit: "pcs", price: 14500, cost: 9800, stock: 1700, min: 500, icon: Box },
  { id: 18, name: "Sakelar ganda", sku: "SKL-002", category: "Aksesori", unit: "pcs", price: 17500, cost: 11000, stock: 900, min: 300, icon: Plug },
  { id: 19, name: "Lampu LED 18 W", sku: "LMP-018", category: "Penerangan", unit: "pcs", price: 45000, cost: 32000, stock: 800, min: 300, icon: Lightbulb },
  { id: 20, name: "Pengikat kabel 15 cm", sku: "TIE-015", category: "Aksesori", unit: "pcs", price: 750, cost: 350, stock: 8600, min: 2000, icon: Box },
]
type Product = (typeof initialProducts)[number]
type CartRow = { item: Product; count: number }
type Sale = { time: string; total: number; paid: number; discount: number; items: CartRow[] }
type Overlay = { type: "cart" | "pay" } | { type: "stock"; id: number } | { type: "receipt"; sale: Sale; justSaved?: boolean }

const formatter = new Intl.NumberFormat("id-ID")
const editableQuantity = new Intl.NumberFormat("id-ID", { useGrouping: false, maximumFractionDigits: 2 })
const money = (value: number) => "Rp" + formatter.format(value)
const quantity = (value: number) => formatter.format(value / 100)
const stock = (item: Product) => quantity(item.stock) + " " + item.unit
const lineTotal = (item: Product, count: number) => Math.round(item.price * count / 100)
const shortTime = () => new Intl.DateTimeFormat("id-ID", { hour: "2-digit", minute: "2-digit", timeZone: "Asia/Jakarta" }).format(new Date())
const criteria = ["Semua", "Kabel", "Aksesori", "Penerangan"]
const catalogPageSize = 12
const cashDenominations = [2000, 5000, 10000, 20000, 50000, 100000]
const exampleSale: Sale = { time: "09.18", total: 12000, paid: 15000, discount: 500, items: [{ item: initialProducts[0], count: 250 }] }

function Amount({ label, value }: { label: string; value: string }) {
  return <div className="flex items-center justify-between gap-3 text-sm">
    <span className="text-muted-foreground">{label}</span><strong className="text-right tabular-nums">{value}</strong>
  </div>
}

function ProductIcon({ product }: { product: Product }) {
  const Icon = product.icon
  return <span className={cn("grid size-10 shrink-0 place-items-center rounded-xl", {
    Kabel: "bg-indigo-100 text-indigo-700",
    Aksesori: "bg-sky-100 text-sky-800",
    Penerangan: "bg-amber-100 text-amber-800",
  }[product.category])}><Icon size={19} aria-hidden="true" /></span>
}

function QuantityStepper({ item, count, onChange, compactWhenEmpty = false }: {
  item: Product
  count: number
  onChange: (count: number) => void
  compactWhenEmpty?: boolean
}) {
  const [draft, setDraft] = useState<string | null>(null)
  const [error, setError] = useState("")
  const display = editableQuantity.format(count / 100)
  const compact = compactWhenEmpty && count === 0

  function commit(text: string) {
    setDraft(null)
    if (!text.trim()) return
    const normalized = text.trim().replace(",", ".")
    const syntax = item.unit === "m" ? /^\d+(\.\d{1,2})?$/ : /^\d+$/
    const next = Math.round(Number(normalized) * 100)
    if (!syntax.test(normalized) || !Number.isSafeInteger(next)) {
      setError(item.unit === "m" ? "Maksimal dua angka desimal." : "Jumlah pcs harus bulat.")
    } else if (next > item.stock) {
      setError("Stok tersedia " + stock(item) + ".")
    } else {
      setError("")
      onChange(next)
    }
  }

  return <div className="grid shrink-0 justify-items-end gap-1">
    <div className={cn("flex items-center overflow-hidden rounded-xl border", compact ? "border-transparent" : "bg-card")} role="group" aria-label={"Jumlah " + item.name}>
      {!compact && <><Button type="button" variant="ghost" size="icon" className="size-12 rounded-none text-primary"
        aria-label={"Kurangi " + item.name} disabled={count === 0}
        onClick={() => { setError(""); onChange(Math.max(0, count - 100)) }}><Minus /></Button>
      <Input type="text" className="w-12 rounded-none border-y-0 p-0 text-center tabular-nums focus-visible:z-10"
        value={draft ?? display} inputMode={item.unit === "m" ? "decimal" : "numeric"} enterKeyHint="done" autoComplete="off"
        aria-label={"Jumlah " + item.name + " (" + item.unit + ")"}
        onFocus={event => { setDraft(display); setError(""); event.currentTarget.select() }}
        onChange={event => setDraft(event.currentTarget.value)}
        onBlur={event => commit(event.currentTarget.value)}
        onKeyDown={event => { if (event.key === "Enter") { event.preventDefault(); event.currentTarget.blur() } }} /></>}
      <Button type="button" variant="secondary" size="icon" className={cn("size-12", !compact && "rounded-none")}
        aria-label={"Tambah " + item.name} disabled={count >= item.stock}
        onClick={() => { setError(""); onChange(Math.min(item.stock, count + 100)) }}><Plus /></Button>
    </div>
    {error && <p role="alert" className="max-w-36 text-right text-xs text-destructive">{error}</p>}
  </div>
}

function CartItems({ rows, onCount }: { rows: CartRow[]; onCount: (id: number, count: number) => void }) {
  if (!rows.length) return <div className="rounded-xl border border-dashed p-7 text-center">
    <ShoppingBag className="mx-auto mb-3 size-6 text-muted-foreground" aria-hidden="true" />
    <p className="font-semibold">Keranjang kosong</p><p className="mt-1 text-sm text-muted-foreground">Pilih barang dari katalog.</p>
  </div>
  return <ul className="divide-y divide-border">
    {rows.map(({ item, count }) => <li key={item.id} className="grid gap-2 py-2.5">
      <div className="flex items-start justify-between gap-2">
        <div className="min-w-0">
          <p className="break-words text-sm font-semibold">{item.name}</p>
          <p className="text-xs text-muted-foreground">{money(item.price)} / {item.unit}</p>
        </div>
        <strong className="shrink-0 text-sm tabular-nums">{money(lineTotal(item, count))}</strong>
      </div>
      <div className="flex items-start justify-between gap-2">
        <QuantityStepper item={item} count={count} onChange={value => onCount(item.id, value)} />
        <Button variant="ghost" size="icon" className="size-12 shrink-0 text-muted-foreground" onClick={() => onCount(item.id, 0)} aria-label={"Hapus " + item.name}><Trash2 /></Button>
      </div>
    </li>)}
  </ul>
}

function CartContents({ rows, subtotal, onCount, onPay }: {
  rows: CartRow[]
  subtotal: number
  onCount: (id: number, count: number) => void
  onPay: () => void
}) {
  return <div className="flex min-h-0 flex-1 flex-col gap-4">
    <div className="min-h-0 flex-auto overflow-y-auto overscroll-contain" role="region"
      aria-label="Daftar barang di keranjang" tabIndex={0}>
      <CartItems rows={rows} onCount={onCount} />
    </div>
    <div className="grid shrink-0 gap-3">
      <Separator />
      <Amount label="Subtotal" value={money(subtotal)} />
      <Button className="w-full" disabled={!rows.length} onClick={onPay}>Bayar tunai<ArrowRight /></Button>
    </div>
  </div>
}

function RupiahInput({ id, value, onValueChange }: { id: string; value: string; onValueChange: (value: string) => void }) {
  return <NumericFormat id={id} customInput={Input} className="tabular-nums" inputMode="numeric"
    prefix="Rp" thousandSeparator="." decimalSeparator="," decimalScale={0} allowNegative={false}
    placeholder="Rp0" value={value} valueIsNumericString
    isAllowed={({ floatValue }) => floatValue === undefined || Number.isSafeInteger(floatValue)}
    onValueChange={({ value }) => onValueChange(value)} />
}

function PaymentForm({ subtotal, processing, onPay }: {
  subtotal: number
  processing: boolean
  onPay: (paid: number, discount: number) => void
}) {
  const [discountText, setDiscount] = useState("")
  const [discountOpen, showDiscount] = useState(false)
  const [reason, setReason] = useState("")
  const [cash, setCash] = useState("")
  const [error, setError] = useState("")
  const discount = Number(discountText) || 0
  const total = subtotal - discount
  const paid = Number(cash) || 0
  const canPay = total >= 0
  const suggested = cashDenominations.filter(amount => amount > total).slice(0, 2)
  function submit(event: FormEvent) {
    event.preventDefault()
    if (processing) return
    if (!/^\d*$/.test(discountText) || discount > subtotal) return setError("Masukkan potongan antara Rp0 dan subtotal.")
    if (discount && !reason.trim()) return setError("Isi alasan potongan.")
    if (!/^\d+$/.test(cash) || !Number.isSafeInteger(paid) || paid < total) return setError("Uang yang diterima masih kurang atau tidak valid.")
    onPay(paid, discount)
  }
  return <form onSubmit={submit} onChange={() => { if (error) setError("") }}>
    <fieldset disabled={processing} className="grid min-w-0 gap-4">
    <div className="rounded-xl bg-primary px-4 py-3 text-primary-foreground">
      <p className="text-sm opacity-90">Total yang harus dibayar</p>
      <p className="mt-1 text-3xl font-bold tracking-tight tabular-nums">{money(Math.max(0, total))}</p>
    </div>
    {canPay && <div className="grid grid-cols-3 gap-2" role="group" aria-label="Pilihan nominal tunai">
      {[total, ...suggested].map(amount => <Button key={amount} type="button"
        variant={cash !== "" && paid === amount ? "secondary" : "outline"}
        aria-pressed={cash !== "" && paid === amount}
        className="min-w-0 px-1.5 text-xs tabular-nums sm:text-sm"
        onClick={() => { setCash(String(amount)); setError("") }}>
        {amount === total ? "Uang pas" : money(amount)}
      </Button>)}
    </div>}
    <div className="grid gap-2"><Label htmlFor="cash">Uang diterima</Label><RupiahInput id="cash" value={cash} onValueChange={setCash} /></div>
    <div className="rounded-xl bg-muted px-4 py-3" aria-live="polite">
      <Amount label={canPay && cash && paid < total ? "Kurang" : "Kembalian"}
        value={canPay && cash ? money(Math.abs(paid - total)) : "—"} />
    </div>
    {discountOpen ? <div className="grid gap-2">
      <div className="flex items-center justify-between gap-2">
        <Label htmlFor="discount">Potongan</Label>
        <Button type="button" variant="ghost" className="px-2 text-xs text-muted-foreground"
          onClick={() => { showDiscount(false); setDiscount(""); setReason(""); setError("") }}>Hapus potongan</Button>
      </div>
      <RupiahInput id="discount" value={discountText} onValueChange={setDiscount} />
      {discount > 0 && <><Label htmlFor="discount-reason">Alasan potongan</Label><Input id="discount-reason" value={reason} onChange={e => setReason(e.target.value)} /></>}
    </div> : <Button type="button" variant="ghost" className="justify-self-start px-1 text-primary" onClick={() => showDiscount(true)}><Plus />Tambah potongan</Button>}
    {error && <p className="text-sm text-destructive" role="alert">{error}</p>}
    <Button type="submit" disabled={processing} aria-busy={processing} className="sticky bottom-0 w-full disabled:opacity-85">
      {processing ? <><LoaderCircle className="motion-safe:animate-spin" aria-hidden="true" />Memproses pembayaran…</> : "Bayar"}
    </Button>
    </fieldset>
    <span role="status" className="sr-only">{processing ? "Pembayaran sedang diproses." : ""}</span>
  </form>
}

function PaymentSuccessMark() {
  return <div className="relative mb-2 grid size-16 place-items-center" aria-hidden="true">
    <span className="payment-success-ring absolute inset-0 rounded-full border-2 border-primary/35" />
    <div className="payment-success-mark grid size-16 place-items-center rounded-full bg-primary text-primary-foreground">
      <svg viewBox="0 0 32 32" className="size-9" fill="none" stroke="currentColor" strokeWidth="3.5" strokeLinecap="round" strokeLinejoin="round">
        <path className="payment-success-check" pathLength="1" d="m7 16 6 6L25 10" />
      </svg>
    </div>
  </div>
}

export default function App() {
  const [page, setPage] = useState<Page>("Kasir")
  const [products, setProducts] = useState(initialProducts)
  const [sales, setSales] = useState([exampleSale])
  const [cart, setCart] = useState<Record<number, number>>({})
  const [logs, setLogs] = useState([{ title: "Barang masuk", detail: "Kabel NYM 2×1,5 · +100 m", time: "09.03" }])
  const [query, setQuery] = useState("")
  const [filter, setFilter] = useState("Semua")
  const [limit, setLimit] = useState(catalogPageSize)
  const [overlay, setOverlay] = useState<Overlay | null>(null)
  const [processing, setProcessing] = useState(false)
  const pendingPayment = useRef<number | null>(null)

  useEffect(() => () => {
    if (pendingPayment.current !== null) window.clearTimeout(pendingPayment.current)
  }, [])
  const selling = page === "Kasir"
  const catalog = selling || page === "Stok"
  const lowCount = products.filter(item => item.stock <= item.min).length
  const rows = products.filter(item => cart[item.id]).map(item => ({ item, count: cart[item.id] }))
  const subtotal = rows.reduce((sum, row) => sum + lineTotal(row.item, row.count), 0)
  const selected = overlay && "id" in overlay ? products.find(item => item.id === overlay.id) : null
  const visible = products.filter(item => [item.name, item.sku, item.category].join(" ").toLowerCase().includes(query.trim().toLowerCase()) &&
    (filter === "Semua" || item.category === filter || (filter === "Menipis" && item.stock <= item.min)))
  const remaining = visible.length - limit

  function go(next: Page) {
    setPage(next)
    setQuery("")
    setFilter("Semua")
    setLimit(catalogPageSize)
    window.scrollTo(0, 0)
  }

  function setCount(id: number, count: number) {
    setCart(current => ({ ...current, [id]: count }))
  }

  function addOne(item: Product) {
    setCart(current => ({ ...current, [item.id]: Math.min(item.stock, (current[item.id] ?? 0) + 100) }))
  }

  function completeSale(paid: number, discount: number) {
    if (pendingPayment.current !== null) return
    setProcessing(true)
    pendingPayment.current = window.setTimeout(() => {
      const sale = { time: shortTime(), total: subtotal - discount, paid, discount, items: rows }
      setSales(current => [sale, ...current])
      setProducts(current => current.map(item => ({ ...item, stock: item.stock - (cart[item.id] ?? 0) })))
      setLogs(current => [{ time: sale.time, title: "Penjualan tunai", detail: money(sale.total) + " · " + rows.length + " jenis barang" }, ...current])
      setCart({})
      setOverlay({ type: "receipt", sale, justSaved: true })
      pendingPayment.current = null
      setProcessing(false)
    }, 500)
  }

  function navigation(mobile: boolean) {
    return <nav aria-label="Navigasi utama" className={mobile ? "grid grid-cols-4 gap-1" : "grid gap-1"}>
      {pages.map(([label, Icon]) => <Button key={label} variant={page === label ? "secondary" : "ghost"} aria-current={page === label ? "page" : undefined}
        onClick={() => go(label)} className={cn("min-h-12 min-w-0", mobile ? "flex-col gap-1 px-1 text-[11px]" : "justify-start gap-3", page === label && "bg-primary/10 text-primary")}>
        <Icon aria-hidden="true" />{label}
      </Button>)}
    </nav>
  }

  let sheet: ReactNode = null
  if (overlay?.type === "cart") {
    sheet = <><SheetHeader className="shrink-0"><SheetTitle>Keranjang</SheetTitle><SheetDescription>{rows.length} jenis barang</SheetDescription></SheetHeader>
      <CartContents rows={rows} subtotal={subtotal} onCount={setCount} onPay={() => setOverlay({ type: "pay" })} /></>
  } else if (overlay?.type === "pay") {
    sheet = <><SheetHeader><SheetTitle>Pembayaran tunai</SheetTitle><SheetDescription>{rows.length} jenis barang · Subtotal {money(subtotal)}</SheetDescription></SheetHeader>
      <PaymentForm subtotal={subtotal} processing={processing} onPay={completeSale} /></>
  } else if (overlay?.type === "stock" && selected) {
    sheet = <><SheetHeader><SheetTitle>{selected.name}</SheetTitle><SheetDescription>{selected.sku} · {selected.category}</SheetDescription></SheetHeader>
      <Amount label="Stok fisik" value={stock(selected)} /><Amount label="Stok minimum" value={quantity(selected.min) + " " + selected.unit} /><Separator />
      <Amount label="Harga jual" value={money(selected.price)} /><Amount label="Modal rata-rata" value={money(selected.cost)} /></>
  } else if (overlay?.type === "receipt") {
    const sale = overlay.sale
    const details = <>
      <ul className="grid gap-3">{sale.items.map(({ item, count }) => <li key={item.id}><Amount label={item.name + " · " + quantity(count) + " " + item.unit} value={money(lineTotal(item, count))} /></li>)}</ul>
      <Separator />
      {sale.discount > 0 && <Amount label="Potongan" value={money(sale.discount)} />}
    </>
    sheet = <><SheetHeader className={overlay.justSaved ? "items-center text-center !pl-12" : undefined}>
      {overlay.justSaved && <PaymentSuccessMark />}
      <SheetTitle className={overlay.justSaved ? "text-lg font-bold" : undefined}>{overlay.justSaved ? "Pembayaran berhasil" : "Rincian penjualan"}</SheetTitle>
      <SheetDescription>{sale.time} WIB · Tunai · {sale.items.length} jenis barang</SheetDescription>
    </SheetHeader>
      {overlay.justSaved ? <div className="rounded-xl bg-secondary p-4 text-secondary-foreground">
        <p className="text-sm font-medium">Kembalian</p>
        <p className="mt-1 text-3xl font-bold tracking-tight tabular-nums">{money(sale.paid - sale.total)}</p>
      </div> : details}
      <Amount label="Total penjualan" value={money(sale.total)} /><Amount label="Uang diterima" value={money(sale.paid)} />
      {!overlay.justSaved && <Amount label="Kembalian" value={money(sale.paid - sale.total)} />}
      {overlay.justSaved && <details className="rounded-xl border px-3">
        <summary className="min-h-12 cursor-pointer py-3 font-medium">Rincian barang</summary>
        <div className="grid gap-3 pb-3">{details}</div>
      </details>}
      <Button onClick={() => { if (overlay.justSaved) go("Kasir"); setOverlay(null) }}>
        {overlay.justSaved ? <><Plus />Transaksi baru</> : "Tutup rincian"}
      </Button></>
  }

  return <>
    <header className="border-b bg-card">
      <div className="mx-auto flex h-16 max-w-[1440px] items-center justify-between px-4 sm:px-8">
        <div className="flex items-center gap-2.5 font-bold tracking-tight"><span className="grid size-9 place-items-center rounded-xl bg-primary text-primary-foreground"><Zap className="size-5" aria-hidden="true" /></span>AJT POS</div>
        <Badge variant="outline" className="text-muted-foreground">Data contoh</Badge>
      </div>
    </header>
    <div className="mx-auto grid max-w-[1440px] lg:grid-cols-[184px_minmax(0,1fr)]">
      <aside className="hidden border-r bg-card p-4 lg:block">{navigation(false)}</aside>
      <main className={cn("min-h-[calc(100svh-65px)] min-w-0 p-4 sm:p-8", selling ? "pb-40" : "pb-24", "lg:pb-8")}>
        <div className="mb-5 flex flex-wrap items-end justify-between gap-3 sm:mb-6">
          <div>
            <h1 className="text-2xl font-bold tracking-tight sm:text-[32px]">{page === "Stok" ? "Inventori" : page === "Aktivitas" ? "Log aktivitas" : page}</h1>
            <p className="mt-1 text-sm text-muted-foreground">{selling ? "Penjualan tunai" : page === "Stok" ? products.length + " barang · " + lowCount + " menipis" : page === "Penjualan" ? "Hari ini · WIB" : "Pergerakan stok dan transaksi"}</p>
          </div>
        </div>
        {catalog && <div className={cn("grid items-start gap-5", selling && "xl:grid-cols-[minmax(0,1fr)_320px]")}>
          <div className="grid min-w-0 gap-4">
            <div className="sticky top-0 z-[5] grid min-w-0 gap-3 bg-background py-2">
            <div className="relative"><Search size={17} className="pointer-events-none absolute left-3.5 top-3.5 text-muted-foreground" aria-hidden="true" />
              <Input type="search" className="bg-card pl-10" placeholder="Cari nama, SKU, atau kategori" aria-label="Cari barang" value={query}
                onChange={e => { setQuery(e.target.value); setLimit(catalogPageSize) }}
                onKeyDown={event => {
                  if (!selling || event.key !== "Enter" || !query.trim()) return
                  const exact = visible.find(item => item.sku.toLowerCase() === query.trim().toLowerCase())
                  const match = exact ?? (visible.length === 1 ? visible[0] : undefined)
                  if (!match || (cart[match.id] ?? 0) >= match.stock) return
                  event.preventDefault()
                  addOne(match)
                  setQuery("")
                  setLimit(catalogPageSize)
                }} />
            </div>
            <div className="-mx-1 flex gap-1 overflow-x-auto p-1" aria-label="Filter barang">
              {(selling ? criteria : ["Semua", "Menipis", ...criteria.slice(1)]).map(category =>
                <Button key={category} variant={filter === category ? "secondary" : "outline"} onClick={() => { setFilter(category); setLimit(catalogPageSize) }}
                  aria-pressed={filter === category} className={cn("shrink-0", category === "Menipis" && filter !== category && "text-amber-800")}>
                  {category}{category === "Menipis" && <span className="tabular-nums">{lowCount}</span>}
                </Button>)}
            </div>
            </div>
            <Card className="gap-0 overflow-hidden py-0">
              <CardHeader className="flex flex-row items-center justify-between gap-2 px-3 py-3 sm:px-4">
                <CardTitle>{selling ? "Katalog barang" : "Stok barang"}</CardTitle>
                <span className="text-xs text-muted-foreground" aria-live="polite">{visible.length} barang</span>
              </CardHeader>
              <Separator />
              {!visible.length ? <CardContent className="py-6 text-sm text-muted-foreground">Tidak ada barang yang cocok.</CardContent> :
                <ul className="divide-y">
                  {visible.slice(0, limit).map(item => <li className={cn("flex items-center gap-2 px-3 py-2.5 sm:gap-3 sm:px-4", selling && !!cart[item.id] && "bg-primary/5")} key={item.id}>
                    <span className={selling ? "hidden sm:block" : undefined}><ProductIcon product={item} /></span>
                    <div className="min-w-0 flex-1">
                      <p className="break-words text-sm font-semibold leading-snug">{item.name}</p>
                      {selling ? <div className="mt-1 flex flex-wrap items-baseline gap-x-2 gap-y-0.5 text-xs">
                        <span className="font-medium tabular-nums">{money(item.price)} / {item.unit}</span>
                        <span className={item.stock <= item.min ? "text-amber-800" : "text-muted-foreground"}>Stok {stock(item)}</span>
                      </div> : <p className="mt-1 text-xs text-muted-foreground">{item.category} · {item.unit}</p>}
                    </div>
                    {selling ? <QuantityStepper item={item} count={cart[item.id] ?? 0} onChange={value => setCount(item.id, value)}
                      compactWhenEmpty={item.unit === "pcs"} /> : <>
                      <div className="shrink-0 text-right tabular-nums">
                        <p className="text-sm font-semibold">{stock(item)}</p>
                        <p className={cn("text-xs", item.stock <= item.min ? "font-medium text-amber-800" : "text-muted-foreground")}>
                          {item.stock <= item.min ? "Menipis" : money(item.price)}
                        </p>
                      </div>
                      <Button variant="ghost" size="icon" className="size-12 shrink-0" aria-label={"Detail stok " + item.name}
                        onClick={() => setOverlay({ type: "stock", id: item.id })}><ChevronRight /></Button>
                    </>}
                  </li>)}
                </ul>}
              {remaining > 0 && <div className="border-t px-3 py-2.5 sm:px-4">
                <Button variant="outline" className="w-full" onClick={() => setLimit(current => current + catalogPageSize)}>
                  Tampilkan {Math.min(remaining, catalogPageSize)} barang lagi
                </Button>
              </div>}
            </Card>
          </div>
          {selling && <Card className="hidden max-h-[calc(100dvh-13rem)] gap-4 xl:sticky xl:top-4 xl:flex">
            <CardHeader className="flex shrink-0 flex-row items-center justify-between"><CardTitle>Keranjang</CardTitle><Badge variant="secondary">{rows.length}</Badge></CardHeader>
            <CardContent className="flex min-h-0 flex-1 flex-col"><CartContents rows={rows} subtotal={subtotal} onCount={setCount} onPay={() => setOverlay({ type: "pay" })} /></CardContent>
          </Card>}
        </div>}
        {page === "Penjualan" && <div className="grid max-w-xl gap-4">
          <Card className="gap-2 bg-primary text-primary-foreground"><CardHeader className="flex flex-row justify-between"><CardTitle>Total penjualan</CardTitle><CircleDollarSign aria-hidden="true" /></CardHeader>
            <CardContent><p className="text-3xl font-bold tracking-tight tabular-nums">{money(sales.reduce((sum, sale) => sum + sale.total, 0))}</p><p className="mt-1 text-sm opacity-90">{sales.length} transaksi tunai</p></CardContent>
          </Card>
          <Card className="gap-0"><CardHeader><CardTitle>Transaksi terakhir</CardTitle></CardHeader><CardContent className="mt-3 divide-y">
            {sales.map((sale, index) => <Button key={sale.time + "-" + index} variant="ghost" className="h-auto min-h-12 w-full justify-between px-1 py-2" onClick={() => setOverlay({ type: "receipt", sale })}>
              <span className="text-left"><span className="block">Penjualan tunai</span><span className="block text-xs text-muted-foreground">{sale.time} WIB</span></span>
              <strong className="flex items-center gap-2 tabular-nums">{money(sale.total)}<ChevronRight /></strong></Button>)}
          </CardContent></Card>
        </div>}
        {page === "Aktivitas" && <Card className="max-w-xl gap-0"><CardContent className="divide-y">
          {logs.map((log, index) => <div key={log.time + "-" + index} className="flex items-center gap-3 py-3">
            <ArrowDownUp className="size-4 shrink-0 text-primary" aria-hidden="true" /><div className="flex-1"><p className="text-sm font-semibold">{log.title}</p><p className="text-xs text-muted-foreground">{log.detail}</p></div><span className="text-xs text-muted-foreground">{log.time} WIB</span></div>)}
        </CardContent></Card>}
      </main>
    </div>
    <footer className={cn("fixed inset-x-0 bottom-0 z-10 grid gap-2 border-t bg-card px-4 pt-2 pb-[max(0.5rem,env(safe-area-inset-bottom))] xl:hidden", !selling && "lg:hidden")}>
      {selling && <div className="flex items-center gap-2">
        <Button variant="outline" className="shrink-0 gap-1.5 px-2.5" onClick={() => setOverlay({ type: "cart" })}><ShoppingBag />Keranjang<Badge variant="secondary">{rows.length}</Badge></Button>
        <Button className="min-w-0 flex-1 gap-1.5 px-2.5 tabular-nums" onClick={() => setOverlay({ type: "pay" })} disabled={!rows.length}>Bayar {money(subtotal)}</Button>
      </div>}
      <div className="lg:hidden">{navigation(true)}</div>
    </footer>
    <Sheet open={!!overlay} onOpenChange={open => { if (!open && pendingPayment.current === null) setOverlay(null) }}>
      <SheetContent side="bottom" showCloseButton={!processing} className={cn("mx-auto max-h-[90dvh] w-full max-w-xl gap-4 rounded-t-2xl p-4 pb-6 sm:p-6 [&_[data-slot=sheet-header]]:p-0 [&_[data-slot=sheet-header]]:pr-12", overlay?.type === "cart" ? "overflow-hidden" : "overflow-y-auto")}>
        {sheet}
      </SheetContent>
    </Sheet>
  </>
}
