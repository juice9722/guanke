#!/bin/sh
set -eu
umask 077

if [ "$#" -ne 0 ]; then
    printf '%s\n' 'Usage: sh deploy/issue-admin-registration-code.sh' >&2
    exit 2
fi

code=$(openssl rand -hex 16)
digest=$(printf '%s' "$code" | openssl dgst -sha256 | awk '{print $NF}')
case "$digest" in *[!a-f0-9]*|'') exit 1 ;; esac
test "${#code}" -eq 32
test "${#digest}" -eq 64

docker compose exec -T mysql sh -c '
    export MYSQL_PWD="$MYSQL_ROOT_PASSWORD"
    exec mysql --user=root --batch --silent "$MYSQL_DATABASE"
' <<SQL
SET time_zone = '+00:00';
INSERT INTO registration_code (id,digest,target_role,issued_by,created_at,expires_at)
VALUES (UUID(),'$digest','ADMIN','deployment',UTC_TIMESTAMP(6),DATE_ADD(UTC_TIMESTAMP(6), INTERVAL 1 HOUR));
SQL
printf 'Administrator registration code (one use, valid for 1 hour): %s\n' "$code"
