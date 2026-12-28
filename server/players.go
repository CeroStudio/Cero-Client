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
	players, worn := hub.playing(body.Players)
	writeJSON(w, http.StatusOK, M{"players": players, "capes": worn})
}

// Also gives the cape of those who wear one.
func (h *Hub) playing(asked []string) ([]string, map[string]string) {
	h.mu.Lock()
	defer h.mu.Unlock()
	playing := make(map[string]*wsConn) // by uuid and by name
	for uuid, set := range h.clients {
		for c := range set {
			if c.playing {
				playing[uuid] = c
				playing[strings.ToLower(c.name)] = c
			}
		}
	}
	found, worn := []string{}, map[string]string{}
	for _, player := range asked {
		if c := playing[strings.ToLower(player)]; c != nil {
			found = append(found, player)
			if c.cape != "" {
				worn[player] = c.cape
			}
		}
	}
	return found, worn
}

func (h *Hub) setPlaying(c *wsConn, playing bool) {
	h.mu.Lock()
	defer h.mu.Unlock()
	c.playing = playing
}
