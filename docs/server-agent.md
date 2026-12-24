# Server agent (monitoring while the app is closed)

The app watches metrics only while its process is alive; when closed it checks just the active profile's SSH port, about hourly. This optional agent runs **on your server**
once a minute and reports to Telegram. The app does not contain, ask for or see the bot token.

Try it on a test server first. Nothing here is installed automatically.

## What it does and does not do

- Reports CPU and RAM above a limit and their recovery (two readings in a row, recovery 5 points lower).
- Reports when a listed `host:port` stops answering TCP, and when it answers again.
- **A server cannot report its own outage.** To learn that server A is down, run the agent on
  another machine B with `TARGETS=a=A-address:22`. If B is down too, nothing is sent.
- A TCP answer only shows the port is open, not that the service behind it works.
- Detection takes about 2–3 minutes. A message Telegram did not accept is retried on the next run.
- Optional URL, certificate and backup-status checks: see [monitoring.md](monitoring.md).
- Disk, Docker and services are not checked. Alerts from the agent do not appear in the app's history.

Requirements: Linux with systemd 235 or newer and Python 3.6 or newer; outbound HTTPS to `api.telegram.org`.

## Telegram

1. Create a bot with `@BotFather` and keep the token secret.
2. Send your bot one message, then open `https://api.telegram.org/bot<TOKEN>/getUpdates` on your own
   computer and copy `chat.id`. Do not paste the token anywhere else.

## Install

Review the files in `agent/` first, copy that folder to the server, then:

```sh
sudo install -d -m 755 /usr/local/lib/genzxid-agent /etc/genzxid-agent
sudo install -m 644 genzxid_agent.py /usr/local/lib/genzxid-agent/
sudo install -m 600 -o root -g root agent.env.example /etc/genzxid-agent/agent.env
sudoedit /etc/genzxid-agent/agent.env      # fill in token, chat id, limits, targets
sudo install -m 644 genzxid-agent.service genzxid-agent.timer /etc/systemd/system/
sudo systemctl daemon-reload
sudo systemctl enable --now genzxid-agent.timer
```

The service runs as a systemd `DynamicUser`: a temporary account without home, shell, password,
groups or capabilities, with a read-only system. Only root can read the environment file.

## Check

```sh
python3 /usr/local/lib/genzxid-agent/genzxid_agent.py --dry-run   # prints the readings; sends and saves nothing
sudo systemctl start genzxid-agent.service   # one real run
journalctl -u genzxid-agent.service -n 20
```

To test delivery, set `CPU_LIMIT=1` for a few minutes, then restore it.

## Remove

```sh
sudo systemctl disable --now genzxid-agent.timer
sudo rm /etc/systemd/system/genzxid-agent.{service,timer}
sudo rm -r /usr/local/lib/genzxid-agent /etc/genzxid-agent /var/lib/private/genzxid-agent
sudo systemctl daemon-reload
```

If the token may have leaked, revoke it with `@BotFather` (`/revoke`).
