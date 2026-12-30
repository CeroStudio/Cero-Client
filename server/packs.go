package main

import (
	"crypto/rand"
	"database/sql"
	"encoding/json"
	"errors"
	"net/http"
	"regexp"
	"slices"
	"strings"
	"time"
	"unicode"
	"unicode/utf8"
)

// A player shares the mods of an instance with a key. Only the list is here: the launcher of the friend
// downloads the files again from Modrinth and CurseForge.
const (
	packKeep     = 30 * 24 * time.Hour
	packMaxSize  = 1 << 20
	packMaxFiles = 2000
	packMaxKeys  = 20 // for one player: the oldest goes away
	packKeySize  = 12
	// Without those that look alike. 32 of them: a byte gives each one as often.
	packLetters = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ"
)

var (
	packKey     = regexp.MustCompile(`^[` + packLetters + `]{12}$`)
	packVersion = regexp.MustCompile(`^[A-Za-z0-9][A-Za-z0-9 ._+-]{0,59}$`)
	packSha1    = regexp.MustCompile(`^[0-9a-f]{40}$`)
	packNumber  = regexp.MustCompile(`^[1-9][0-9]{0,9}$`)
	packLoaders = []string{"vanilla", "fabric", "forge", "neoforge", "quilt"}
	packKinds   = []string{"mods", "resourcepacks", "shaderpacks"}
)

type packFile struct {
	Kind string `json:"kind"`
	File string `json:"file"`
	Sha1 string `json:"sha1"`
	Site string `json:"site"`
	// Only for CurseForge: Modrinth finds a file with its hash.
	Project string `json:"project,omitempty"`
	Release string `json:"release,omitempty"`
	Off     bool   `json:"off,omitempty"`
}

type sharedPack struct {
	Name   string     `json:"name"`
	Game   string     `json:"game"`
	Loader string     `json:"loader"`
	Build  string     `json:"build"`
	Files  []packFile `json:"files"`
	// Names of the files that no site has.
	Missing []string `json:"missing"`
}

func packText(text string, max int) bool {
	return text != "" && len(text) <= max && utf8.ValidString(text) && !strings.ContainsFunc(text, unicode.IsControl)
}

func (p *sharedPack) valid() bool {
	if !packText(p.Name, 127) || !packVersion.MatchString(p.Game) || !slices.Contains(packLoaders, p.Loader) ||
		(p.Build != "" && !packVersion.MatchString(p.Build)) || len(p.Files)+len(p.Missing) > packMaxFiles || len(p.Files)+len(p.Missing) == 0 {
		return false
	}
	for _, name := range p.Missing {
		if !packText(name, 255) {
			return false
		}
	}
	for _, f := range p.Files {
		if !slices.Contains(packKinds, f.Kind) || !packText(f.File, 255) || strings.ContainsAny(f.File, `/\`) || f.File[0] == '.' || !packSha1.MatchString(f.Sha1) {
			return false
		}
		switch f.Site {
		case "modrinth":
			if f.Project != "" || f.Release != "" {
				return false
			}
		case "curseforge":
			if !packNumber.MatchString(f.Project) || !packNumber.MatchString(f.Release) {
				return false
			}
		default:
			return false
		}
	}
	return true
}

func newPackKey() string {
	random := make([]byte, packKeySize)
	_, _ = rand.Read(random) // never fails
	for i, b := range random {
		random[i] = packLetters[int(b)%len(packLetters)]
	}
	return string(random)
}

func handlePackShare(w http.ResponseWriter, r *http.Request) {
	var pack sharedPack
	r.Body = http.MaxBytesReader(w, r.Body, packMaxSize)
	if err := readJSON(r, &pack); err != nil || !pack.valid() {
		writeJSON(w, http.StatusBadRequest, M{"error": "invalid_pack"})
		return
	}
	content, err := json.Marshal(pack) // what we know, and nothing else
	if err != nil {
		writeJSON(w, http.StatusInternalServerError, M{"error": "internal"})
		return
	}
	key, err := savePack(userFromCtx(r).UUID, string(content), time.Now())
	if err != nil {
		writeJSON(w, http.StatusInternalServerError, M{"error": "internal"})
		return
	}
	writeJSON(w, http.StatusCreated, M{"key": key, "days": int(packKeep / (24 * time.Hour))})
}

// The same list keeps its key, for a new period.
func savePack(owner, content string, now time.Time) (string, error) {
	tx, err := db.Begin()
	if err != nil {
		return "", err
	}
	defer func() { _ = tx.Rollback() }()
	if _, err := tx.Exec(`DELETE FROM shared_packs WHERE expires_at <= ?`, now.UnixMilli()); err != nil {
		return "", err
	}
	end := now.Add(packKeep).UnixMilli()
	var key string
	err = tx.QueryRow(`SELECT key FROM shared_packs WHERE owner_uuid = ? AND content = ?`, owner, content).Scan(&key)
	if err == nil {
		if _, err := tx.Exec(`UPDATE shared_packs SET expires_at = ? WHERE key = ?`, end, key); err != nil {
			return "", err
		}
		return key, tx.Commit()
	}
	if !errors.Is(err, sql.ErrNoRows) {
		return "", err
	}
	key = newPackKey()
	if _, err := tx.Exec(`INSERT INTO shared_packs (key, owner_uuid, content, expires_at) VALUES (?, ?, ?, ?)`, key, owner, content, end); err != nil {
		return "", err
	}
	if _, err := tx.Exec(`DELETE FROM shared_packs WHERE owner_uuid = ? AND key NOT IN
		(SELECT key FROM shared_packs WHERE owner_uuid = ? ORDER BY expires_at DESC, rowid DESC LIMIT ?)`, owner, owner, packMaxKeys); err != nil {
		return "", err
	}
	return key, tx.Commit()
}

func handlePackGet(w http.ResponseWriter, r *http.Request) {
	key := r.PathValue("key")
	var content string
	err := sql.ErrNoRows
	if packKey.MatchString(key) {
		err = db.QueryRow(`SELECT content FROM shared_packs WHERE key = ? AND expires_at > ?`, key, nowMillis()).Scan(&content)
	}
	if errors.Is(err, sql.ErrNoRows) {
		writeJSON(w, http.StatusNotFound, M{"error": "not_found"})
		return
	}
	if err != nil {
		writeJSON(w, http.StatusInternalServerError, M{"error": "internal"})
		return
	}
	writeJSON(w, http.StatusOK, json.RawMessage(content))
}
