# CeroClient server

Friends, messages, invitations to a world and skin library. The launcher talks to it in HTTPS on port 3134.

## Start it

Once, on a machine with Docker, where the domain of the launcher points:

1. A Let's Encrypt certificate for this domain, in `/etc/letsencrypt`. With Apache already on the machine:

   ```bash
   sudo certbot certonly --apache -d www.arcadiafr.fr
   ```

2. The server:

   ```bash
   docker run -d -i --name ceroboot --restart unless-stopped --stop-timeout 40 -v /var/run/docker.sock:/var/run/docker.sock -v ceroboot-state:/state ghcr.io/cerostudio/ceroclient-server:main ceroboot -state /state/ceroboot.json -tls www.arcadiafr.fr
   ```

`ceroboot` starts the server in a second container, `ceroclient-server`, and starts again with the machine. It looks for
a new image every 30 seconds, installs it, and goes back to the previous one if the new one crashes at startup. The
server reads a renewed certificate by itself.

`ceroboot` does not update itself: `docker rm -f ceroboot`, `docker pull` the image, then the command above.
It controls Docker, so it has the rights of an administrator of the machine.

## Use it

| | |
|---|---|
| Logs | `docker logs -f ceroclient-server` |
| Commands (`help`) | `docker attach --sig-proxy=false ceroclient-server`, Ctrl+C to leave |
| Stop | `docker stop ceroboot` |
| Data | the volume `ceroclient-data`, kept by the updates |

## Invitations to a world

Both games connect here, and the server passes on what they send: the players never see the address of each other.
This traffic uses the connection of the server, twice: it comes in, then goes out. A guest is limited to 2 MB per second
on average, a host to 7 guests, and the whole server to 100 guests (`RELAY_MAX`). Nothing is kept.

## Keys of the modpacks

A player shares the mods of an instance with a key. The server only keeps the list (version, loader, names and hashes
of the files), never the mods, for 30 days and at most 20 keys per player.

## CurseForge

The launcher finds the mods of CurseForge through this server, because its API needs a key that must stay secret.
Ask for one on https://console.curseforge.com, then start `ceroboot` with `-docker-arg -e -docker-arg CURSEFORGE_KEY=...` at the end.
Without it, the launcher only shows Modrinth.

## On your computer

Without `TLS_CERT` and `TLS_KEY`, the server speaks HTTP. The launcher only accepts that from this computer:
`CERO_API=http://localhost:3134`.
