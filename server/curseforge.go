package main

import (
	"bytes"
	"encoding/json"
	"io"
	"net/http"
	"net/url"
	"os"
	"regexp"
	"sync"
	"time"
)

// CurseForge only answers with a key, which must not be in the launcher: anyone could take it.
// Without CURSEFORGE_KEY, the launcher does not show CurseForge.
var (
	curseforgeKey    = os.Getenv("CURSEFORGE_KEY")
	curseforgeURL    = "https://api.curseforge.com/v1/"
	curseforgeClient = &http.Client{Timeout: 15 * time.Second}
	curseforgeCache  = answerCache{answers: map[string]cachedAnswer{}}

	// What the launcher needs, and nothing else.
	curseforgePath = regexp.MustCompile(`^mods/(search|[0-9]{1,10}|[0-9]{1,10}/files)$`)
	curseforgeArgs = []string{"classId", "gameVersion", "index", "modLoaderType", "pageSize", "searchFilter", "sortField", "sortOrder"}
)

const (
	curseforgeKeep    = 10 * time.Minute
	curseforgeAnswers = 200
	curseforgeMaxSize = 8 << 20
	curseforgeMaxKept = 512 << 10
	curseforgeMaxIDs  = 50
)

type cachedAnswer struct {
	body []byte
	end  time.Time
}

type answerCache struct {
	mu      sync.Mutex
	answers map[string]cachedAnswer
}

func (c *answerCache) get(key string) []byte {
	c.mu.Lock()
	defer c.mu.Unlock()
	if one, ok := c.answers[key]; ok && time.Now().Before(one.end) {
		return one.body
	}
	return nil
}

func (c *answerCache) put(key string, body []byte) {
	if len(body) > curseforgeMaxKept {
		return
	}
	c.mu.Lock()
	defer c.mu.Unlock()
	now := time.Now()
	if len(c.answers) >= curseforgeAnswers {
		for k, one := range c.answers {
			if now.After(one.end) {
				delete(c.answers, k)
			}
		}
	}
	for k := range c.answers { // any of them
		if len(c.answers) < curseforgeAnswers {
			break
		}
		delete(c.answers, k)
	}
	c.answers[key] = cachedAnswer{body, now.Add(curseforgeKeep)}
}

// Many mods or files at once, for the modpacks.
func handleCurseforgeList(w http.ResponseWriter, r *http.Request) {
	path := r.PathValue("path")
	name := map[string]string{"mods": "modIds", "mods/files": "fileIds"}[path]
	if curseforgeKey == "" || name == "" {
		writeJSON(w, http.StatusNotFound, M{"error": "not_found"})
		return
	}
	var asked map[string][]uint32
	r.Body = http.MaxBytesReader(w, r.Body, 4096)
	if err := readJSON(r, &asked); err != nil || len(asked[name]) == 0 || len(asked[name]) > curseforgeMaxIDs {
		writeJSON(w, http.StatusBadRequest, M{"error": "bad_request"})
		return
	}
	body, _ := json.Marshal(M{name: asked[name]})
	answerCurseforge(w, r, http.MethodPost, curseforgeURL+path, body)
}

func handleCurseforge(w http.ResponseWriter, r *http.Request) {
	path := r.PathValue("path")
	if curseforgeKey == "" || (path != "status" && !curseforgePath.MatchString(path)) {
		writeJSON(w, http.StatusNotFound, M{"error": "not_found"})
		return
	}
	if path == "status" {
		writeJSON(w, http.StatusOK, M{"ok": true})
		return
	}
	asked, query := r.URL.Query(), url.Values{}
	for _, name := range curseforgeArgs {
		if value := asked.Get(name); value != "" && len(value) <= 100 {
			query.Set(name, value)
		}
	}
	if path == "mods/search" {
		query.Set("gameId", "432") // Minecraft
	}
	answerCurseforge(w, r, http.MethodGet, curseforgeURL+path+"?"+query.Encode(), nil)
}

func answerCurseforge(w http.ResponseWriter, r *http.Request, method, address string, question []byte) {
	key := address + "\n" + string(question)
	body := curseforgeCache.get(key)
	if body == nil {
		req, err := http.NewRequestWithContext(r.Context(), method, address, bytes.NewReader(question))
		if err != nil {
			writeJSON(w, http.StatusBadRequest, M{"error": "bad_request"})
			return
		}
		req.Header.Set("x-api-key", curseforgeKey)
		req.Header.Set("Accept", "application/json")
		if question != nil {
			req.Header.Set("Content-Type", "application/json")
		}
		res, err := curseforgeClient.Do(req)
		if err != nil {
			writeJSON(w, http.StatusBadGateway, M{"error": "curseforge_unreachable"})
			return
		}
		defer res.Body.Close()
		if res.StatusCode == http.StatusNotFound {
			writeJSON(w, http.StatusNotFound, M{"error": "not_found"})
			return
		}
		body, err = io.ReadAll(io.LimitReader(res.Body, curseforgeMaxSize+1))
		if err != nil || res.StatusCode != http.StatusOK || len(body) > curseforgeMaxSize {
			writeJSON(w, http.StatusBadGateway, M{"error": "curseforge_unreachable"})
			return
		}
		curseforgeCache.put(key, body)
	}
	w.Header().Set("Content-Type", "application/json")
	_, _ = w.Write(body)
}
