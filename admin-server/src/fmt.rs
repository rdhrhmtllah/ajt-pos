//! Format angka dan tanggal, sama dengan aplikasi: Rp12.500, jumlah 1,5 (disimpan ×100), jam WIB.
#![allow(dead_code)] // sebagian fungsi hanya dipakai uji atau CLI

pub const DAY_MS: i64 = 86_400_000;
pub const WIB_MS: i64 = 7 * 3_600_000;

pub const BULAN: [&str; 12] = ["Jan", "Feb", "Mar", "Apr", "Mei", "Jun", "Jul", "Agu", "Sep", "Okt", "Nov", "Des"];
pub const BULAN_PANJANG: [&str; 12] =
    ["Januari", "Februari", "Maret", "April", "Mei", "Juni", "Juli", "Agustus", "September", "Oktober", "November", "Desember"];
const HARI: [&str; 7] = ["Min", "Sen", "Sel", "Rab", "Kam", "Jum", "Sab"];

pub fn thousands(n: i64) -> String {
    let s = n.unsigned_abs().to_string();
    let mut out = String::new();
    for (i, c) in s.chars().enumerate() {
        if i > 0 && (s.len() - i) % 3 == 0 {
            out.push('.');
        }
        out.push(c);
    }
    if n < 0 {
        format!("-{out}")
    } else {
        out
    }
}

pub fn rp(n: i64) -> String {
    format!("Rp{}", thousands(n))
}

pub fn qty(units: i64) -> String {
    let neg = units < 0;
    let a = units.unsigned_abs();
    let whole = (a / 100) as i64;
    let frac = a % 100;
    let mut s = thousands(whole);
    if frac != 0 {
        let f = format!("{frac:02}");
        s.push(',');
        s.push_str(f.trim_end_matches('0'));
    }
    if neg {
        format!("-{s}")
    } else {
        s
    }
}

pub fn unit(code: &str) -> String {
    match code {
        "PCS" => "pcs".into(),
        "METER" => "m".into(),
        c => c.into(),
    }
}

/// Tanggal sipil dari jumlah hari sejak 1970-01-01 (algoritme Howard Hinnant).
pub fn civil(days: i64) -> (i64, u32, u32) {
    let z = days + 719_468;
    let era = z.div_euclid(146_097);
    let doe = z - era * 146_097;
    let yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365;
    let y = yoe + era * 400;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let d = (doy - (153 * mp + 2) / 5 + 1) as u32;
    let m = if mp < 10 { mp + 3 } else { mp - 9 } as u32;
    (if m <= 2 { y + 1 } else { y }, m, d)
}

pub fn days_from_civil(y: i64, m: u32, d: u32) -> i64 {
    let y = if m <= 2 { y - 1 } else { y };
    let era = y.div_euclid(400);
    let yoe = y - era * 400;
    let m = m as i64;
    let doy = (153 * (if m > 2 { m - 3 } else { m + 9 }) + 2) / 5 + d as i64 - 1;
    let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    era * 146_097 + doe - 719_468
}

/// Hari WIB (jumlah hari sejak epoch) untuk waktu ms.
pub fn wib_day(ms: i64) -> i64 {
    (ms + WIB_MS).div_euclid(DAY_MS)
}

/// Awal hari WIB (ms UTC) untuk hari ke-n.
pub fn day_start_ms(day: i64) -> i64 {
    day * DAY_MS - WIB_MS
}

pub fn iso_day(day: i64) -> String {
    let (y, m, d) = civil(day);
    format!("{y:04}-{m:02}-{d:02}")
}

pub fn parse_day(s: &str) -> Option<i64> {
    let mut it = s.splitn(3, '-');
    let y: i64 = it.next()?.parse().ok()?;
    let m: u32 = it.next()?.parse().ok()?;
    let d: u32 = it.next()?.parse().ok()?;
    if !(1..=12).contains(&m) || !(1..=31).contains(&d) || !(2000..=2200).contains(&y) {
        return None;
    }
    Some(days_from_civil(y, m, d))
}

pub fn parse_month(s: &str) -> Option<(i64, u32)> {
    let (y, m) = s.split_once('-')?;
    let y: i64 = y.parse().ok()?;
    let m: u32 = m.parse().ok()?;
    ((1..=12).contains(&m) && (2000..=2200).contains(&y)).then_some((y, m))
}

pub fn dt(ms: i64) -> String {
    let local = ms + WIB_MS;
    let (y, m, d) = civil(local.div_euclid(DAY_MS));
    let secs = local.rem_euclid(DAY_MS) / 1000;
    format!("{d} {} {y} {:02}.{:02}", BULAN[m as usize - 1], secs / 3600, secs % 3600 / 60)
}

pub fn date_label(iso: &str) -> String {
    match parse_day(iso) {
        Some(day) => {
            let (_, m, d) = civil(day);
            format!("{}, {d} {}", HARI[(day + 4).rem_euclid(7) as usize], BULAN[m as usize - 1])
        }
        None => iso.into(),
    }
}

pub fn ago(ms: i64, now: i64) -> String {
    let s = (now - ms).max(0) / 1000;
    match s {
        0..=59 => "baru saja".into(),
        60..=3599 => format!("{} menit lalu", s / 60),
        3600..=86_399 => format!("{} jam lalu", s / 3600),
        _ => format!("{} hari lalu", s / 86_400),
    }
}

pub const STAGES: [(&str, &str); 5] = [
    ("RECEIVED", "Diterima"),
    ("WORKING", "Dikerjakan"),
    ("WAITING", "Menunggu persetujuan"),
    ("READY", "Siap diambil"),
    ("COLLECTED", "Sudah diambil"),
];

pub fn stage_label(key: &str) -> String {
    STAGES.iter().find(|(k, _)| *k == key).map(|(_, l)| l.to_string()).unwrap_or_else(|| key.into())
}

pub fn kind_label(k: &str) -> String {
    match k {
        "MASUK" => "Barang masuk",
        "PENJUALAN" => "Penjualan",
        "SERVIS" => "Servis",
        "KOREKSI" => "Koreksi",
        "OPNAME" => "Opname",
        other => other,
    }
    .into()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn angka() {
        for (n, want) in [(0, "0"), (150, "1,5"), (18100, "181"), (123_456_789, "1.234.567,89"), (-250, "-2,5"), (-50, "-0,5")] {
            assert_eq!(qty(n), want, "qty({n})");
        }
        assert_eq!(rp(1_234_567), "Rp1.234.567");
        assert_eq!(rp(-500), "Rp-500");
    }

    #[test]
    fn tanggal() {
        let day = parse_day("2026-12-22").unwrap();
        assert_eq!(iso_day(day), "2026-12-22");
        assert_eq!(date_label("2026-12-22"), "Sel, 22 Des");
        assert_eq!(civil(days_from_civil(2024, 2, 29)), (2024, 2, 29));
        // 22 Des 2026 00.30 WIB = 21 Des 17.30 UTC
        let ms = day_start_ms(day) + 30 * 60_000;
        assert_eq!(dt(ms), "22 Des 2026 00.30");
        assert_eq!(wib_day(ms), day);
    }
}
