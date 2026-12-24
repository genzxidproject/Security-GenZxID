#!/bin/sh
# Runs your backup command and records its real result for the app and the agent.
# Usage: genzxid-backup-status.sh /var/lib/genzxid-backup/status.json command [args...]
# The file holds only a status and a time: never command output, paths or credentials.
[ "$#" -ge 2 ] || { echo "usage: $0 STATUS_FILE command [args...]" >&2; exit 2; }
file=$1
shift

record() {
    printf '{"status":"%s","finished_at":%s}\n' "$1" "$(date +%s)" > "$file.tmp" &&
        chmod 644 "$file.tmp" && mv "$file.tmp" "$file"
}

record running || exit 2
# The command keeps the caller's umask; only the status file is made readable to others.
"$@"
code=$?
if [ "$code" -eq 0 ]; then record success; else record failed; fi
exit "$code"
