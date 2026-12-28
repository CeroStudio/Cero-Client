package main

import (
	"net/http"
	"slices"
)

// The game has the pictures: only their names are here.
var capes = []string{"ceroclient"}

func capeOf(uuid string) string {
	var cape string
	_ = db.QueryRow(`SELECT cape FROM users WHERE uuid = ?`, uuid).Scan(&cape)
	return cape
}

func handleCapeGet(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, http.StatusOK, M{"cape": capeOf(userFromCtx(r).UUID), "capes": capes})
}

// An empty name takes the cape off.
func handleCapeSet(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Cape string `json:"cape"`
	}
	r.Body = http.MaxBytesReader(w, r.Body, 1024)
	if err := readJSON(r, &body); err != nil || (body.Cape != "" && !slices.Contains(capes, body.Cape)) {
		writeJSON(w, http.StatusBadRequest, M{"error": "invalid_cape"})
		return
	}
	uuid := userFromCtx(r).UUID
	if _, err := db.Exec(`UPDATE users SET cape = ? WHERE uuid = ?`, body.Cape, uuid); err != nil {
		writeJSON(w, http.StatusInternalServerError, M{"error": "internal"})
		return
	}
	hub.setCape(uuid, body.Cape)
	writeJSON(w, http.StatusOK, M{"cape": body.Cape})
}

func (h *Hub) setCape(uuid, cape string) {
	h.mu.Lock()
	defer h.mu.Unlock()
	for c := range h.clients[uuid] {
		c.cape = cape
	}
}
