FROM postgres:17-alpine

COPY init-app-user.sh /tmp/init-app-user.sh.tmp
COPY init-app-user.sql /tmp/init-app-user.sql.tmp

RUN sed '1s/^\xef\xbb\xbf//' /tmp/init-app-user.sh.tmp > /docker-entrypoint-initdb.d/10-create-app-user.sh && \
    sed '1s/^\xef\xbb\xbf//' /tmp/init-app-user.sql.tmp > /usr/local/share/init-app-user.sql && \
    rm /tmp/init-app-user.sh.tmp /tmp/init-app-user.sql.tmp && \
    chmod 0555 /docker-entrypoint-initdb.d/10-create-app-user.sh
