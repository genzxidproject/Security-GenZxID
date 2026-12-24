# URL, certificate and backup monitoring

Nothing is checked until you configure it, and no status is shown that was not observed.

## In the app (Settings → Service monitoring)

**URL and SSL.** Add up to 10 `http`/`https` addresses. Each check is one `GET` from the phone:
status code, time to the response headers, and the expiry of the certificate. Redirects are not
followed (a 3xx counts as an answer), 400 and above count as failed, and certificate verification
is never switched off — an expired or untrusted certificate shows as a TLS failure without a date.
Addresses with `user:password`, `?query` or `#fragment` are refused so no secret is stored.

**Backup.** For a saved SSH profile, give the path of a status file on that server. The app runs
only `head -c 4096 -- '<path>'` over a session you already opened.

```json
{"status": "success", "finished_at": 1767225600}
```

`status` is `success`, `failed` or `running` (then the time is when it started). A success or a
running job older than the limit you choose counts as stale.

Automatic checks need Server alerts turned on and run every 5 minutes while the app process is
alive. An HTTP failure or recovery needs two checks in a row (about 5–10 minutes).

## Writing the status file

`agent/genzxid-backup-status.sh` wraps any backup command and records its exit code. Review it,
then try it on a test server:

```sh
sudo install -m 755 genzxid-backup-status.sh /usr/local/bin/
sudo install -d -m 755 /var/lib/genzxid-backup
# in the existing backup job, put the wrapper in front of the command:
/usr/local/bin/genzxid-backup-status.sh /var/lib/genzxid-backup/status.json /usr/local/bin/my-backup
```

The job must be able to write that folder. An exit code of 0 is all "success" means: it does not
prove the backup can be restored. Test restores separately. Keep backup credentials where your
backup tool already keeps them; the wrapper never sees or stores them.

## While the app is closed

The [server agent](server-agent.md) can check the same things from a server: set `URLS`,
`SSL_WARN_DAYS`, `BACKUP_STATUS_FILE` and `BACKUP_MAX_AGE_HOURS`. Its results go to Telegram and
do not appear in the app.
