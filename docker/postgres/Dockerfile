FROM postgres:17-alpine

COPY init-app-user.sh /tmp/init-app-user.sh.tmp
COPY init-app-user.sql /tmp/init-app-user.sql.tmp

RUN dd if=/tmp/init-app-user.sh.tmp of=/docker-entrypoint-initdb.d/10-create-app-user.sh bs=1 skip=3 && \
    dd if=/tmp/init-app-user.sql.tmp of=/usr/local/share/init-app-user.sql bs=1 skip=3 && \
    rm /tmp/init-app-user.sh.tmp /tmp/init-app-user.sql.tmp && \
    chmod 0555 /docker-entrypoint-initdb.d/10-create-app-user.sh
