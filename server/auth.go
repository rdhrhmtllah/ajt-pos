package main

import (
	"crypto/pbkdf2"
	"crypto/rand"
	"crypto/sha256"
	"crypto/subtle"
	"database/sql"
	"encoding/base64"
	"encoding/hex"
	"errors"
	"strings"
	"time"
)

const (
	pbkdfIterations = 310_000
	sessionLifetime = 30 * 24 * time.Hour
	pairLifetime    = 10 * time.Minute
	maxLoginFailure = 5
	loginLockout    = 5 * time.Minute
)

func randomToken(n int) string {
	b := make([]byte, n)
	if _, err := rand.Read(b); err != nil {
		panic(err)
	}
	return base64.RawURLEncoding.EncodeToString(b)
}

func hashToken(token string) string {
	sum := sha256.Sum256([]byte(token))
	return hex.EncodeToString(sum[:])
}

func hashPassword(password string, salt []byte) []byte {
	key, err := pbkdf2.Key(sha256.New, password, salt, pbkdfIterations, 32)
	if err != nil {
		panic(err)
	}
	return key
}

var errWeakPassword = errors.New("sandi minimal 10 karakter")

func setPassword(db *sql.DB, username, password string) error {
	username = strings.TrimSpace(username)
	if username == "" || len(username) > 64 {
		return errors.New("nama pengguna 1–64 karakter")
	}
	if len([]rune(password)) < 10 {
		return errWeakPassword
	}
	salt := make([]byte, 16)
	rand.Read(salt)
	_, err := db.Exec(`INSERT INTO users(username, salt, hash, created_at) VALUES(?,?,?,?)
		ON CONFLICT(username) DO UPDATE SET salt=excluded.salt, hash=excluded.hash`,
		username, salt, hashPassword(password, salt), nowMillis())
	return err
}

// checkLogin mengembalikan nama pengguna resmi bila cocok. Percobaan gagal dibatasi per nama pengguna.
func checkLogin(db *sql.DB, username, password string) (string, error) {
	key := strings.ToLower(strings.TrimSpace(username))
	var failures int
	var until int64
	db.QueryRow(`SELECT failures, until FROM login_failures WHERE key=?`, key).Scan(&failures, &until)
	if until > nowMillis() {
		return "", errors.New("terlalu banyak percobaan. Coba lagi beberapa menit lagi")
	}
	var name string
	var salt, hash []byte
	err := db.QueryRow(`SELECT username, salt, hash FROM users WHERE username=?`, key).Scan(&name, &salt, &hash)
	if err != nil {
		salt, hash = make([]byte, 16), make([]byte, 32) // samakan waktu proses
	}
	ok := subtle.ConstantTimeCompare(hashPassword(password, salt), hash) == 1 && err == nil
	if !ok {
		failures++
		lock := int64(0)
		if failures >= maxLoginFailure {
			lock, failures = time.Now().Add(loginLockout).UnixMilli(), 0
		}
		db.Exec(`INSERT INTO login_failures(key, failures, until) VALUES(?,?,?)
			ON CONFLICT(key) DO UPDATE SET failures=excluded.failures, until=excluded.until`, key, failures, lock)
		return "", errors.New("nama pengguna atau sandi salah")
	}
	db.Exec(`DELETE FROM login_failures WHERE key=?`, key)
	return name, nil
}

func createSession(db *sql.DB, username string) (string, error) {
	token := randomToken(32)
	db.Exec(`DELETE FROM sessions WHERE expires_at < ?`, nowMillis())
	_, err := db.Exec(`INSERT INTO sessions(token_hash, username, expires_at) VALUES(?,?,?)`,
		hashToken(token), username, time.Now().Add(sessionLifetime).UnixMilli())
	return token, err
}

func sessionUser(db *sql.DB, token string) string {
	if token == "" {
		return ""
	}
	var name string
	err := db.QueryRow(`SELECT s.username FROM sessions s JOIN users u ON u.username = s.username
		WHERE s.token_hash=? AND s.expires_at > ?`, hashToken(token), nowMillis()).Scan(&name)
	if err != nil {
		return ""
	}
	return name
}

// Kode pairing: 8 huruf/angka tanpa karakter yang mirip (0/O, 1/I/L), berlaku 10 menit, sekali pakai.
const pairAlphabet = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"

func normalizeCode(code string) string {
	return strings.ToUpper(strings.NewReplacer("-", "", " ", "").Replace(strings.TrimSpace(code)))
}

func createPairCode(db *sql.DB, by string) (string, time.Time, error) {
	b := make([]byte, 8)
	rand.Read(b)
	var sb strings.Builder
	for i, x := range b {
		if i == 4 {
			sb.WriteByte('-')
		}
		sb.WriteByte(pairAlphabet[int(x)%len(pairAlphabet)])
	}
	code := sb.String()
	exp := time.Now().Add(pairLifetime)
	db.Exec(`DELETE FROM pair_codes WHERE expires_at < ?`, nowMillis())
	_, err := db.Exec(`INSERT INTO pair_codes(code_hash, created_by, expires_at) VALUES(?,?,?)`,
		hashToken(normalizeCode(code)), by, exp.UnixMilli())
	return code, exp, err
}

var errPairCode = errors.New("kode pairing salah atau sudah kedaluwarsa")

// pairDevice menukar kode pairing dengan token perangkat. Token hanya dikirim sekali; server menyimpan hash-nya.
func pairDevice(db *sql.DB, code, name string) (id, token string, err error) {
	tx, err := db.Begin()
	if err != nil {
		return "", "", err
	}
	defer tx.Rollback()
	res, err := tx.Exec(`DELETE FROM pair_codes WHERE code_hash=? AND expires_at > ?`, hashToken(normalizeCode(code)), nowMillis())
	if err != nil {
		return "", "", err
	}
	if n, _ := res.RowsAffected(); n != 1 {
		return "", "", errPairCode
	}
	name = strings.TrimSpace(name)
	if name == "" {
		name = "HP kasir"
	}
	if len([]rune(name)) > 60 {
		name = string([]rune(name)[:60])
	}
	id, token = randomToken(9), randomToken(32)
	if _, err := tx.Exec(`INSERT INTO devices(id, name, token_hash, created_at) VALUES(?,?,?,?)`,
		id, name, hashToken(token), nowMillis()); err != nil {
		return "", "", err
	}
	return id, token, tx.Commit()
}

func deviceForToken(db *sql.DB, token string) (string, bool) {
	if token == "" {
		return "", false
	}
	var id string
	err := db.QueryRow(`SELECT id FROM devices WHERE token_hash=? AND revoked_at IS NULL`, hashToken(token)).Scan(&id)
	return id, err == nil
}
