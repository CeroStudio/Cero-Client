package main

import (
	"crypto/rand"
	"encoding/hex"
	"log"
	"net/http"
	"os"
	"regexp"
	"strconv"
	"sync"
	"time"

	"github.com/gorilla/websocket"
)

// A player opens the world of the game to some friends. Their games never see each other: both launchers connect
// here, and what one sends goes to the other. Nothing is read nor kept, and nobody learns an address.

const (
	maxGuests       = 7 // the game accepts 8 players in such a world
	maxInvited      = 50
	relayMessage    = 64 * 1024
	relayBytesPerS  = 2 * 1024 * 1024 // for each guest
	relayBurst      = 8 * 1024 * 1024 // the world is sent when the guest arrives
	hostAnswerWait  = 15 * time.Second
	absentHostWait  = time.Minute
	relayWriteWait  = 30 * time.Second
	defaultRelayMax = 100
)

var versionRe = regexp.MustCompile(`^[0-9A-Za-z._-]{1,32}$`)

type world struct {
	version string
	invited map[string]bool
	tunnels map[string]*tunnel
}

type tunnel struct {
	host, guest string
	ready       chan *websocket.Conn // the side of the host
	stop        chan struct{}
	once        sync.Once
}

func (t *tunnel) close() { t.once.Do(func() { close(t.stop) }) }

type Worlds struct {
	mu     sync.Mutex
	open   map[string]*world // by host
	joins  map[string]*tunnel
	max    int
	relays int
}

var worlds = newWorlds()

func newWorlds() *Worlds {
	max, err := strconv.Atoi(os.Getenv("RELAY_MAX"))
	if err != nil || max < 0 {
		max = defaultRelayMax
	}
	return &Worlds{open: make(map[string]*world), joins: make(map[string]*tunnel), max: max}
}

func handleWorldInvite(w http.ResponseWriter, r *http.Request) {
	me := userFromCtx(r)
	var body struct {
		To      string `json:"to"`
		Version string `json:"version"`
	}
	r.Body = http.MaxBytesReader(w, r.Body, 4*1024)
	if err := readJSON(r, &body); err != nil || !versionRe.MatchString(body.Version) {
		writeJSON(w, http.StatusBadRequest, M{"error": "invalid"})
		return
	}
	if !areFriends(me.UUID, body.To) {
		writeJSON(w, http.StatusForbidden, M{"error": "not_friends"})
		return
	}
	if !hub.isOnline(me.UUID) || !hub.isOnline(body.To) {
		writeJSON(w, http.StatusConflict, M{"error": "friend_offline"})
		return
	}
	if !worlds.invite(me.UUID, body.To, body.Version) {
		writeJSON(w, http.StatusTooManyRequests, M{"error": "too_many_requests"})
		return
	}
	hub.notify(body.To, M{"type": "world_invite", "from": me, "version": body.Version})
	writeJSON(w, http.StatusOK, M{"ok": true})
}

func handleWorldClose(w http.ResponseWriter, r *http.Request) {
	worlds.close(userFromCtx(r).UUID)
	writeJSON(w, http.StatusOK, M{"ok": true})
}

func (s *Worlds) invite(host, guest, version string) bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	opened := s.open[host]
	if opened == nil {
		opened = &world{invited: make(map[string]bool), tunnels: make(map[string]*tunnel)}
		s.open[host] = opened
	}
	if len(opened.invited) >= maxInvited && !opened.invited[guest] {
		return false
	}
	opened.version = version
	opened.invited[guest] = true
	return true
}

func (s *Worlds) close(host string) {
	s.mu.Lock()
	opened := s.open[host]
	delete(s.open, host)
	s.mu.Unlock()
	if opened == nil {
		return
	}
	for _, t := range opened.tunnels {
		t.close()
	}
	for guest := range opened.invited {
		hub.notify(guest, M{"type": "world_closed", "from": host})
	}
}

// The launcher of the host lost its connection. It comes back alone, unless it was closed.
func (s *Worlds) hostLeft(host string) {
	s.mu.Lock()
	opened := s.open[host]
	s.mu.Unlock()
	if opened == nil {
		return
	}
	time.AfterFunc(absentHostWait, func() {
		s.mu.Lock()
		same := s.open[host] == opened
		s.mu.Unlock()
		if same && !hub.isOnline(host) {
			s.close(host)
		}
	})
}

// They are not friends anymore.
func (s *Worlds) separate(a, b string) {
	for _, pair := range [][2]string{{a, b}, {b, a}} {
		s.mu.Lock()
		opened := s.open[pair[0]]
		invited := opened != nil && opened.invited[pair[1]]
		var stopped []*tunnel
		if invited {
			delete(opened.invited, pair[1])
			for _, t := range opened.tunnels {
				if t.guest == pair[1] {
					stopped = append(stopped, t)
				}
			}
		}
		s.mu.Unlock()
		for _, t := range stopped {
			t.close()
		}
		if invited {
			hub.notify(pair[1], M{"type": "world_closed", "from": pair[0]})
		}
	}
}

// Null with the reason if this player cannot come now.
func (s *Worlds) begin(host, guest string) (id string, t *tunnel, reason string) {
	random := make([]byte, 16)
	if _, err := rand.Read(random); err != nil {
		return "", nil, "internal"
	}
	id = hex.EncodeToString(random)
	s.mu.Lock()
	defer s.mu.Unlock()
	opened := s.open[host]
	if opened == nil || !opened.invited[guest] {
		return "", nil, "not_invited"
	}
	if len(opened.tunnels) >= maxGuests || s.relays >= s.max {
		return "", nil, "full"
	}
	t = &tunnel{host: host, guest: guest, ready: make(chan *websocket.Conn), stop: make(chan struct{})}
	opened.tunnels[id] = t
	s.joins[id] = t
	s.relays++
	return id, t, ""
}

func (s *Worlds) end(id string, t *tunnel) {
	t.close()
	s.mu.Lock()
	defer s.mu.Unlock()
	delete(s.joins, id)
	if opened := s.open[t.host]; opened != nil {
		delete(opened.tunnels, id)
	}
	s.relays--
}

// The host answers once.
func (s *Worlds) answer(id, host string) *tunnel {
	s.mu.Lock()
	defer s.mu.Unlock()
	t := s.joins[id]
	if t == nil || t.host != host {
		return nil
	}
	delete(s.joins, id)
	return t
}

// ?host=UUID for the guest, then ?id=ID for the host, who received it.
func handleRelay(w http.ResponseWriter, r *http.Request) {
	me := userFromCtx(r)
	if id := r.URL.Query().Get("id"); id != "" {
		t := worlds.answer(id, me.UUID)
		if t == nil {
			writeJSON(w, http.StatusNotFound, M{"error": "not_found"})
			return
		}
		conn, err := upgrader.Upgrade(w, r, nil)
		if err != nil {
			return
		}
		select {
		case t.ready <- conn: // closed by the guest from now on
		case <-t.stop:
			_ = conn.Close()
		}
		return
	}

	host := r.URL.Query().Get("host")
	if !areFriends(me.UUID, host) {
		writeJSON(w, http.StatusForbidden, M{"error": "not_friends"})
		return
	}
	id, t, reason := worlds.begin(host, me.UUID)
	if t == nil {
		writeJSON(w, http.StatusForbidden, M{"error": reason})
		return
	}
	defer worlds.end(id, t)
	guest, err := upgrader.Upgrade(w, r, nil)
	if err != nil {
		return
	}
	defer guest.Close()
	if !hub.notify(host, M{"type": "world_join", "id": id, "from": me}) {
		return
	}
	select {
	case other := <-t.ready:
		defer other.Close()
		log.Printf("[WORLD %s] %s joins the world of %s", ts(), me.UUID, host)
		sent := t.run(guest, other)
		log.Printf("[WORLD %s] %s leaves the world of %s - %d KB", ts(), me.UUID, host, sent/1024)
	case <-time.After(hostAnswerWait):
	case <-t.stop:
	}
}

// Until one of them stops.
func (t *tunnel) run(guest, host *websocket.Conn) int64 {
	var total int64
	var count sync.Mutex
	budget := &budget{left: relayBurst, last: time.Now()}
	copyTo := func(from, to *websocket.Conn) {
		defer t.close()
		from.SetReadLimit(relayMessage)
		_ = from.SetReadDeadline(time.Now().Add(pongWait))
		from.SetPongHandler(func(string) error { return from.SetReadDeadline(time.Now().Add(pongWait)) })
		for {
			kind, data, err := from.ReadMessage()
			if err != nil || kind != websocket.BinaryMessage {
				return
			}
			budget.take(len(data))
			_ = to.SetWriteDeadline(time.Now().Add(relayWriteWait))
			if to.WriteMessage(websocket.BinaryMessage, data) != nil {
				return
			}
			// The other side can be slow: this one is still there.
			_ = from.SetReadDeadline(time.Now().Add(pongWait))
			count.Lock()
			total += int64(len(data))
			count.Unlock()
		}
	}
	go copyTo(guest, host)
	go copyTo(host, guest)
	ticker := time.NewTicker(pingInterval)
	defer ticker.Stop()
	for {
		select {
		case <-t.stop:
			count.Lock()
			defer count.Unlock()
			return total
		case <-ticker.C:
			for _, c := range []*websocket.Conn{guest, host} {
				_ = c.WriteControl(websocket.PingMessage, nil, time.Now().Add(writeWait))
			}
		}
	}
}

// Slows down what would use the whole connection of the server.
type budget struct {
	mu   sync.Mutex
	left float64
	last time.Time
}

func (b *budget) take(size int) {
	b.mu.Lock()
	now := time.Now()
	b.left = min(b.left+now.Sub(b.last).Seconds()*relayBytesPerS, relayBurst)
	b.last = now
	b.left -= float64(size)
	wait := time.Duration(-b.left / relayBytesPerS * float64(time.Second))
	b.mu.Unlock()
	if wait > 0 {
		time.Sleep(wait)
	}
}
