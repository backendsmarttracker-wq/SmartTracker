#!/bin/sh
# Reloads nginx after certbot's deploy hook touches /etc/letsencrypt/renewal-marker.
# Runs in the background inside the nginx container; certbot gets no Docker socket.
set -eu
marker=/etc/letsencrypt/renewal-marker
stamp=/var/run/nginx-cert-loaded
touch "$stamp"
(
    while sleep 3600; do
        # shellcheck disable=SC3013 # busybox ash supports -nt
        if [ -f "$marker" ] && [ "$marker" -nt "$stamp" ]; then
            if nginx -t -q; then
                nginx -s reload && touch "$stamp" && echo "nginx reloaded after certificate renewal"
            else
                echo "certificate renewed but nginx -t failed; keeping the running configuration" >&2
            fi
        fi
    done
) &
