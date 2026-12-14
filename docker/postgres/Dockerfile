FROM postgres:17-alpine

COPY init-app-user.sh /tmp/init-app-user.sh.tmp
COPY init-app-user.sql /tmp/init-app-user.sql.tmp

RUN for f in /tmp/init-app-user.sh.tmp /tmp/init-app-user.sql.tmp; do \
      firstbyte=$(head -c 1 "$f" | xxd -p); \
      if [ "$firstbyte" = "ef" ]; then \
        dd if="$f" of="$f.nobom" bs=1 skip=3; \
        mv "$f.nobom" "$f"; \
      fi; \
    done && \
    mv /tmp/init-app-user.sh.tmp /docker-entrypoint-initdb.d/10-create-app-user.sh && \
    mv /tmp/init-app-user.sql.tmp /usr/local/share/init-app-user.sql && \
    chmod 0555 /docker-entrypoint-initdb.d/10-create-app-user.sh
