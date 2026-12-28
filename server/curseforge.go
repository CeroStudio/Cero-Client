package main

import (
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
	curseforgeMaxSize = 4 << 20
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
	address := curseforgeURL + path + "?" + query.Encode()

	body := curseforgeCache.get(address)
	if body == nil {
		req, err := http.NewRequestWithContext(r.Context(), http.MethodGet, address, nil)
		if err != nil {
			writeJSON(w, http.StatusBadRequest, M{"error": "bad_request"})
			return
		}
		req.Header.Set("x-api-key", curseforgeKey)
		req.Header.Set("Accept", "application/json")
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
		curseforgeCache.put(address, body)
	}
	w.Header().Set("Content-Type", "application/json")
	_, _ = w.Write(body)
}
