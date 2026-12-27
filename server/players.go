package main

import (
	"net/http"
	"strings"
)

const maxPlayersAsked = 100

// Which of these players use CeroClient right now, by uuid or by name. Only from memory: nothing is kept.
func handlePlayers(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Players []string `json:"players"`
	}
	r.Body = http.MaxBytesReader(w, r.Body, 16*1024)
	if err := readJSON(r, &body); err != nil || len(body.Players) > maxPlayersAsked {
		writeJSON(w, http.StatusBadRequest, M{"error": "invalid_players"})
		return
	}
	writeJSON(w, http.StatusOK, M{"players": hub.playing(body.Players)})
}

func (h *Hub) playing(asked []string) []string {
	h.mu.Lock()
	defer h.mu.Unlock()
	names := make(map[string]bool)
	uuids := make(map[string]bool)
	for uuid, set := range h.clients {
		for c := range set {
			if c.playing {
				uuids[uuid] = true
				names[strings.ToLower(c.name)] = true
			}
		}
	}
	found := []string{}
	for _, player := range asked {
		if id := strings.ToLower(player); uuids[id] || names[id] {
			found = append(found, player)
		}
	}
	return found
}

func (h *Hub) setPlaying(c *wsConn, playing bool) {
	h.mu.Lock()
	defer h.mu.Unlock()
	c.playing = playing
}
