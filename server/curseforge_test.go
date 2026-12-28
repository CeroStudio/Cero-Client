package main

import (
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

func TestCurseforge(t *testing.T) {
	asked := []string{}
	site := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("x-api-key") != "secret" {
			t.Error("the key is missing")
		}
		asked = append(asked, r.URL.String())
		if r.URL.Path == "/mods/9" {
			w.WriteHeader(http.StatusForbidden)
			return
		}
		_, _ = w.Write([]byte(`{"data":[]}`))
	}))
	defer site.Close()
	curseforgeURL = site.URL + "/"
	mux := http.NewServeMux()
	mux.HandleFunc("GET /api/curseforge/{path...}", handleCurseforge)
	mux.HandleFunc("POST /api/curseforge/{path...}", handleCurseforgeList)
	post := func(path, body string) int {
		answer := httptest.NewRecorder()
		mux.ServeHTTP(answer, httptest.NewRequest(http.MethodPost, "/api/curseforge/"+path, strings.NewReader(body)))
		return answer.Code
	}
	get := func(path string) int {
		answer := httptest.NewRecorder()
		mux.ServeHTTP(answer, httptest.NewRequest(http.MethodGet, "/api/curseforge/"+path, nil))
		return answer.Code
	}

	if get("status") != 404 || get("mods/5") != 404 {
		t.Error("closed without a key")
	}
	curseforgeKey = "secret"
	for path, status := range map[string]int{
		"status": 200, "mods/5": 200, "mods/5/files?gameVersion=1.21.1": 200, "mods/9": 502,
		"games": 404, "mods/5/files/6/download-url": 404, "mods/5%2F..%2F..%2Fgames": 404, "mods/x": 404,
	} {
		if got := get(path); got != status {
			t.Errorf("%s: %d instead of %d", path, got, status)
		}
	}
	for body, status := range map[string]int{
		`{"fileIds":[1,2]}`: 200, `{"modIds":[1]}`: 400, `{"fileIds":[]}`: 400, `{"fileIds":["a"]}`: 400, `{"fileIds":[-1]}`: 400,
		`{"fileIds":[1` + strings.Repeat(",1", curseforgeMaxIDs) + `]}`: 400,
	} {
		if got := post("mods/files", body); got != status {
			t.Errorf("%s: %d instead of %d", body, got, status)
		}
	}
	if post("mods", `{"modIds":[5]}`) != 200 || post("mods/5", `{"modIds":[5]}`) != 404 {
		t.Error("list of mods")
	}
	asked = nil
	get("mods/search?gameId=1&searchFilter=a%26b&other=1")
	get("mods/search?searchFilter=a%26b")
	if len(asked) != 1 || asked[0] != "/mods/search?gameId=432&searchFilter=a%26b" {
		t.Errorf("asked %v", asked)
	}
	for i := 0; i < 3*curseforgeAnswers; i++ {
		curseforgeCache.put(string(rune(i)), nil)
	}
	if len(curseforgeCache.answers) > curseforgeAnswers {
		t.Error("the cache has no limit")
	}
}
