package main

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

func TestPacks(t *testing.T) {
	t.Setenv("DATA_DIR", t.TempDir())
	defer initDB().Close()
	for _, uuid := range []string{"a", "b"} {
		if _, err := db.Exec(`INSERT INTO users (uuid, username, created_at) VALUES (?, ?, 0)`, uuid, uuid); err != nil {
			t.Fatal(err)
		}
	}
	mux := http.NewServeMux()
	mux.HandleFunc("POST /api/packs", handlePackShare)
	mux.HandleFunc("GET /api/packs/{key}", handlePackGet)
	ask := func(user, method, path, body string) (int, map[string]any) {
		request := httptest.NewRequest(method, path, strings.NewReader(body))
		answer := httptest.NewRecorder()
		mux.ServeHTTP(answer, request.WithContext(context.WithValue(request.Context(), userCtxKey, &Profile{UUID: user})))
		var json_ map[string]any
		_ = json.Unmarshal(answer.Body.Bytes(), &json_)
		return answer.Code, json_
	}

	const hash = "0123456789012345678901234567890123456789"
	pack := func(name, file string) string {
		return `{"name":"` + name + `","game":"1.21.1","loader":"fabric","build":"0.16.12","files":[` + file + `],"missing":["own.jar"],"other":"x"}`
	}
	good := `{"kind":"mods","file":"a b.jar","sha1":"` + hash + `","site":"modrinth"}`
	status, answer := ask("a", "POST", "/api/packs", pack("One", good))
	key, _ := answer["key"].(string)
	if status != 201 || !packKey.MatchString(key) {
		t.Fatalf("share: %d %v", status, answer)
	}
	status, answer = ask("b", "GET", "/api/packs/"+key, "")
	if status != 200 || answer["name"] != "One" || answer["other"] != nil || len(answer["files"].([]any)) != 1 {
		t.Errorf("read: %d %v", status, answer)
	}
	if _, again := ask("a", "POST", "/api/packs", pack("One", good)); again["key"] != key {
		t.Error("the same list has another key")
	}
	if _, other := ask("b", "POST", "/api/packs", pack("One", good)); other["key"] == key {
		t.Error("two players have the same key")
	}
	for _, bad := range []string{"", "[]", pack("", good), pack(`a\n`, good), pack("One", strings.Replace(good, "a b", "../a", 1)),
		pack("One", strings.Replace(good, "mods", "config", 1)), pack("One", strings.Replace(good, hash, "0", 1)),
		pack("One", strings.Replace(good, "modrinth", "other", 1)), pack("One", strings.Replace(good, "modrinth", "curseforge", 1)),
		pack("One", good+strings.Repeat(","+good, packMaxFiles)), pack(strings.Repeat("a", packMaxSize), good)} {
		if status, _ := ask("a", "POST", "/api/packs", bad); status != 400 {
			t.Errorf("%.80s: %d", bad, status)
		}
	}
	for _, bad := range []string{"none", strings.Repeat("A", packKeySize)} {
		if status, _ := ask("a", "GET", "/api/packs/"+bad, ""); status != 404 {
			t.Errorf("%s: %d", bad, status)
		}
	}

	now := time.Now()
	for i := 0; i < packMaxKeys; i++ {
		if _, err := savePack("a", strings.Repeat("x", i+1), now.Add(time.Duration(i+1)*time.Second)); err != nil {
			t.Fatal(err)
		}
	}
	var kept int
	_ = db.QueryRow(`SELECT COUNT(*) FROM shared_packs WHERE owner_uuid = 'a'`).Scan(&kept)
	if status, _ := ask("a", "GET", "/api/packs/"+key, ""); status != 404 || kept != packMaxKeys {
		t.Errorf("the oldest stays: %d keys", kept)
	}
	if _, err := db.Exec(`UPDATE shared_packs SET expires_at = 1`); err != nil {
		t.Fatal(err)
	}
	if _, err := savePack("b", "new", now); err != nil {
		t.Fatal(err)
	}
	_ = db.QueryRow(`SELECT COUNT(*) FROM shared_packs`).Scan(&kept)
	if kept != 1 {
		t.Errorf("%d keys after their end", kept)
	}
}
