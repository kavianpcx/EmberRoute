package main

import (
	"archive/tar"
	"archive/zip"
	"compress/gzip"
	"crypto/rand"
	"crypto/sha256"
	"encoding/hex"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"runtime"
)

const version = "1.14.9"

type asset struct{ name, hash string }

func engineAsset(os, arch string) (asset, bool) {
	hashes := map[string]string{
		"windows-amd64": "51fe912f6b357aca1863a747e9e521603c922fdc1557eecbef5f1271186c76f1",
		"windows-arm64": "6b7e7f617d02b80d62ea6c8feac940cfa476fd6c3006d75365caa38014a07d2d",
		"darwin-amd64":  "fd04b6a862e146e63d0669d2f94d390e128023a6a0290f25a16f243457d1a4c6",
		"darwin-arm64":  "eabde74438348b7e4566515eb76a7b575578fd38578189ecbd98586e50c462b5",
		"linux-amd64":   "24cadd90f6907ea0c5786a7dd61a3bfc1aa6b6fd0c4455fcf8737b57f6018f33",
	}
	hash, ok := hashes[os+"-"+arch]
	ext := ".tar.gz"
	if os == "windows" {
		ext = ".zip"
	}
	return asset{"sing-box-" + version + "-" + os + "-" + arch + ext, hash}, ok
}

func extractEngine(archive, dir string, a asset) (string, error) {
	f, err := os.Open(archive)
	if err != nil {
		return "", err
	}
	defer f.Close()
	st, err := f.Stat()
	if err != nil {
		return "", err
	}
	if st.Size() > 160<<20 {
		return "", fmt.Errorf("engine archive is too large")
	}
	// Only extract the byte snapshot actually verified; do not re-open the user path.
	snapshot := filepath.Join(dir, "archive")
	dst, err := os.OpenFile(snapshot, os.O_CREATE|os.O_EXCL|os.O_RDWR, 0600)
	if err != nil {
		return "", err
	}
	defer os.Remove(snapshot)
	defer dst.Close()
	h := sha256.New()
	n, err := io.Copy(io.MultiWriter(dst, h), io.LimitReader(f, (160<<20)+1))
	if err != nil {
		return "", err
	}
	if n > 160<<20 || hex.EncodeToString(h.Sum(nil)) != a.hash {
		return "", fmt.Errorf("engine archive does not match the pinned official SHA-256")
	}
	if _, err = dst.Seek(0, 0); err != nil {
		return "", err
	}
	bin := "sing-box"
	if runtime.GOOS == "windows" {
		bin += ".exe"
	}
	target := filepath.Join(dir, bin)
	write := func(r io.Reader, size int64) (string, error) {
		if size < 1 || size > 200<<20 {
			return "", fmt.Errorf("unexpected executable size")
		}
		out, e := os.OpenFile(target, os.O_CREATE|os.O_EXCL|os.O_WRONLY, 0700)
		if e != nil {
			return "", e
		}
		_, e = io.CopyN(out, r, size)
		closeErr := out.Close()
		if e != nil {
			return "", e
		}
		return target, closeErr
	}
	if runtime.GOOS == "windows" {
		z, e := zip.NewReader(dst, n)
		if e != nil {
			return "", e
		}
		for _, item := range z.File {
			if filepath.ToSlash(filepath.Dir(item.Name)) == "sing-box-"+version+"-"+runtime.GOOS+"-"+runtime.GOARCH && filepath.Base(item.Name) == bin && item.Mode().IsRegular() {
				in, e := item.Open()
				if e != nil {
					return "", e
				}
				defer in.Close()
				return write(in, int64(item.UncompressedSize64))
			}
		}
	} else {
		g, e := gzip.NewReader(dst)
		if e != nil {
			return "", e
		}
		defer g.Close()
		tr := tar.NewReader(g)
		for {
			head, e := tr.Next()
			if e == io.EOF {
				break
			}
			if e != nil {
				return "", e
			}
			if head.Name == "sing-box-"+version+"-"+runtime.GOOS+"-"+runtime.GOARCH+"/"+bin && head.Typeflag == tar.TypeReg {
				return write(tr, head.Size)
			}
		}
	}
	return "", fmt.Errorf("expected engine file missing in archive")
}
func randomText(n int) string {
	b := make([]byte, n)
	if _, err := rand.Read(b); err != nil {
		panic(err)
	}
	return hex.EncodeToString(b)
}
