# The bundle with its IAC database already built, and a cache that shortens Java's startup. build-primed.sh builds it.
# It holds no secret: the database has no Cryptograph, so the server creates one from CHTHONIOS_PASSPHRASE.
ARG BUNDLE
FROM ${BUNDLE} AS primed
RUN mkdir -p /home/nonroot/.chthonios/data
COPY --chown=nonroot:nonroot iac /home/nonroot/.chthonios/data/iac
ENV CHTHONIOS_SERVICE_IAC_PRIMED=true

FROM primed
COPY app.aot /app/app.aot
# The cache works only with the collector it was recorded with. Without it, the server starts more slowly.
ENV JAVA_OPTS="-XX:+UseSerialGC -XX:AOTCache=/app/app.aot"
