# Security Guard, Nginx and Docker

Two independent parts. Both only read: neither blocks an address or changes the firewall.

| Part | Works when | Needs |
| --- | --- | --- |
| Page **Settings → Security Guard** and Android alerts | the app process is alive and SSH is connected | nothing installed |
| VPS service and Telegram | always, once installed | the install below |

Try the service on a test server first. Nothing here is installed automatically.

## What is checked

- **Repeated failed SSH logins:** at least the limit (default 5) from one address within 10 minutes.
- **Login after failures:** an address at the limit within 24 hours that then signed in.
- **Login history:** accepted and failed entries of the last 24 hours (app only).
- **Fail2Ban:** service state; in the app also the `sshd` jail (root only).
- **Firewall:** ufw, firewalld and, with root, the packet filter rules.

Sources are the systemd journal (process `sshd` / `sshd-session`), `systemctl`, `fail2ban-client`,
`ufw.conf` and `nft`/`iptables`. Every result shows when it was checked. What cannot be read is shown
as unknown, raises no alert and ends none.

Limits:

- Servers that log SSH only to a file without journald are reported as unreadable.
- A local user who runs their own program named `sshd` can write misleading journal entries.
- Attacks spread over many addresses, each under the limit, raise no warning.
- The app reads at most the newest 2000 entries, the service 5000, and says so in the app when reached.

## Nginx and Docker

In the app: **Settings → Nginx & Docker → Check now**. Watch Nginx with its switch, and containers
with the switch beside each (at most 10).

- **Nginx:** the `nginx` systemd service, and 5xx answers of the last 10 minutes in
  `/var/log/nginx/access.log` (default "combined" style format). Nginx running inside a container, a
  different log path (app) or a custom format is not read; watch the container instead. Reading the
  log needs root or the `adm` group.
- **Docker:** `docker ps`. A watched container raises an alert when it is not running, is unhealthy
  or is gone, seen twice in a row. Unwatched containers never alert. Needs an account that may use
  Docker.

## In the app

Connect, open **Settings → Security Guard**, choose the server and tap **Check now**. Turn on
**Guard this server** and **Server alerts** to be notified; each problem is notified once until it
recovers, and quiet hours and muting apply. An account that is neither root nor in the
`systemd-journal` or `adm` group cannot read the log.

**Administrator addresses** raise no alert in the app. They do not change Fail2Ban.

## VPS service and Telegram

Requirements: Linux with systemd 235 or newer, a `systemd-journal` group, Python 3.7 or newer, and
outbound HTTPS to `api.telegram.org`. Create the bot as described in [server-agent.md](server-agent.md).

Privileges:

- `genzxid-guard.service`: temporary unprivileged account, only extra group `systemd-journal`, no
  capabilities. It holds the Telegram token and reads the journal. That group can read the whole
  journal, not only SSH entries.
- `genzxid-guard-probe.service`: root, limited to `CAP_NET_ADMIN`, no internet access, no token. It
  asks Fail2Ban and the firewall for their state and writes `/run/genzxid-guard/probe.json`
  (state and ban count only). Root is needed for both; `CAP_NET_ADMIN` would also allow changing
  rules, which the script never does.

Review the files in `agent/`, copy the folder to the server, then:

```sh
sudo install -d -m 755 /usr/local/lib/genzxid-guard /etc/genzxid-guard
sudo install -m 644 genzxid_guard.py genzxid_agent.py /usr/local/lib/genzxid-guard/
sudo install -m 600 -o root -g root guard.env.example /etc/genzxid-guard/guard.env
sudoedit /etc/genzxid-guard/guard.env      # token, chat id, ADMIN_IPS
sudo install -m 644 genzxid-guard.service genzxid-guard-probe.service genzxid-guard.timer /etc/systemd/system/
sudo systemctl daemon-reload
sudo systemctl enable --now genzxid-guard.timer
```

`ADMIN_IPS` takes addresses or networks separated by commas; a typo stops the service with an error
in its log. The token stays in the root-only file and is never in the app.

Check:

```sh
sudo python3 /usr/local/lib/genzxid-guard/genzxid_guard.py --probe --dry-run
sudo python3 /usr/local/lib/genzxid-guard/genzxid_guard.py --dry-run     # sends and saves nothing
sudo systemctl start genzxid-guard.service
journalctl -u genzxid-guard -u genzxid-guard-probe -n 20
```

Remove:

```sh
sudo systemctl disable --now genzxid-guard.timer
sudo rm /etc/systemd/system/genzxid-guard.{service,timer} /etc/systemd/system/genzxid-guard-probe.service
sudo rm -r /usr/local/lib/genzxid-guard /etc/genzxid-guard /var/lib/private/genzxid-guard   # includes probe.env
sudo systemctl daemon-reload
```

## Nginx and Docker in the VPS service (optional)

Off unless you create `probe.env`. No secrets belong in it.

```sh
sudo install -m 644 -o root -g root probe.env.example /etc/genzxid-guard/probe.env
sudoedit /etc/genzxid-guard/probe.env      # NGINX_WATCH=yes, DOCKER_CONTAINERS=web,db
```

If the guard was installed from an earlier release, first copy the new `genzxid_guard.py` and both
`.service` files as above and run `sudo systemctl daemon-reload`.

The probe joins the `adm` group to read the access log and keeps only a count.

**Docker access is root access.** Whoever can use the Docker socket can control the whole server,
and no systemd setting of this probe limits that once connected. The script only runs `docker ps`
and only when `DOCKER_CONTAINERS` is set. The probe has no internet access and no token. If you do
not accept this, leave `DOCKER_CONTAINERS` empty.

## Blocking (optional, Fail2Ban)

Do **not** enable this before the recovery steps below work for you.

### Before enabling

1. Confirm you can open your hosting provider's **web console** (VNC/serial) and know the login.
   It works without SSH and without the network rules.
2. Note your public address: the app shows it as the server sees it. Mobile addresses change.
3. Keep one SSH session open while testing. An existing session usually survives a new ban, but do
   not rely on it instead of the console.

### Enable

Replace `ADMIN_ADDRESS` in `agent/fail2ban-genzxid.local.example`, then:

```sh
sudo apt-get install fail2ban        # or your distribution's package
sudo install -m 644 fail2ban-genzxid.local.example /etc/fail2ban/jail.d/genzxid.local
sudo fail2ban-client -t              # configuration test
sudo systemctl enable --now fail2ban
sudo systemctl restart fail2ban
sudo fail2ban-client get sshd ignoreip     # your address must be listed
```

A server without `/var/log/auth.log` also needs `backend = systemd` under `[sshd]`.

### Recovery

From the SSH session you kept open, or from the provider console:

```sh
sudo fail2ban-client set sshd unbanip YOUR_ADDRESS   # one address
sudo fail2ban-client unban --all                     # every ban
sudo systemctl disable --now fail2ban                # stop blocking entirely
sudo rm /etc/fail2ban/jail.d/genzxid.local           # undo this configuration
```

The example bans for 15 minutes only, so a ban also ends by itself. If you changed `bantime`, use
the commands above. This project never enables a firewall; if you enable one, allow your SSH port
first (for example `sudo ufw allow 22/tcp` before `sudo ufw enable`).
