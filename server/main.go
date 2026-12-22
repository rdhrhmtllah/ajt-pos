// ajt-admin: server pusat AJT POS. Menerima sinkron dari HP kasir dan menyajikan web admin (hanya baca).
package main

import (
	"bufio"
	"flag"
	"fmt"
	"log"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"time"
)

func dataDir(flagValue string) string {
	if flagValue != "" {
		return flagValue
	}
	if v := os.Getenv("AJT_DATA"); v != "" {
		return v
	}
	home, _ := os.UserHomeDir()
	return filepath.Join(home, "services", "ajt-pos-admin", "data")
}

func usage() {
	fmt.Fprintln(os.Stderr, `Pemakaian:
  ajt-admin serve [-addr 127.0.0.1:18797] [-data DIR]
  ajt-admin user add NAMA [-data DIR]     (sandi dibaca dari stdin, minimal 10 karakter)
  ajt-admin user list [-data DIR]`)
	os.Exit(2)
}

func main() {
	if len(os.Args) < 2 {
		usage()
	}
	switch os.Args[1] {
	case "serve":
		fs := flag.NewFlagSet("serve", flag.ExitOnError)
		addr := fs.String("addr", "127.0.0.1:18797", "alamat dengar (pakai loopback; dibuka lewat tailscale serve)")
		data := fs.String("data", "", "folder data")
		fs.Parse(os.Args[2:])
		serve(*addr, dataDir(*data))
	case "user":
		if len(os.Args) < 3 {
			usage()
		}
		fs := flag.NewFlagSet("user", flag.ExitOnError)
		data := fs.String("data", "", "folder data")
		switch os.Args[2] {
		case "add":
			if len(os.Args) < 4 {
				usage()
			}
			fs.Parse(os.Args[4:])
			db := mustOpen(dataDir(*data))
			line, _ := bufio.NewReader(os.Stdin).ReadString('\n')
			if err := setPassword(db, os.Args[3], strings.TrimRight(line, "\r\n")); err != nil {
				log.Fatal(err)
			}
			fmt.Println("Pengguna disimpan:", os.Args[3])
		case "list":
			fs.Parse(os.Args[3:])
			list, err := users(mustOpen(dataDir(*data)))
			if err != nil {
				log.Fatal(err)
			}
			for _, u := range list {
				fmt.Println(u)
			}
		default:
			usage()
		}
	default:
		usage()
	}
}

func mustOpen(dir string) *sqlDB {
	if err := os.MkdirAll(dir, 0o700); err != nil {
		log.Fatal(err)
	}
	db, err := openDB(filepath.Join(dir, "ajt-pos.db"))
	if err != nil {
		log.Fatal(err)
	}
	return db
}

func serve(addr, dir string) {
	db := mustOpen(dir)
	pages, err := loadPages()
	if err != nil {
		log.Fatal(err)
	}
	a := &app{db: db, pages: pages}
	srv := &http.Server{Addr: addr, Handler: a.routes(), ReadHeaderTimeout: 10 * time.Second,
		ReadTimeout: 60 * time.Second, WriteTimeout: 60 * time.Second, IdleTimeout: 120 * time.Second}
	log.Printf("ajt-admin mendengar di %s, data %s", addr, dir)
	log.Fatal(srv.ListenAndServe())
}
