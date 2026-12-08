# Management health probes

On the management listener, Kubernetes startup uses `/actuator/health/startup` and readiness uses `/actuator/health/readiness`. Both endpoints check the same local indicators. Both Spring availability and the local Chthonios ready flag must permit traffic. Liveness uses `/actuator/health/liveness`. A solo HTTP instance can pass all three probes without an external broker or peer.

## Approaches

Moving the existing handlers to a management controller would preserve their wire format and startup round trip. Native Actuator groups provide lifecycle handling and let Kubernetes own the startup failure threshold. Use the native groups and keep the old handlers available under the opt-in `health-api` Spring profile.

Use port 9091 by default. Operators can override `management.server.port` and should publish only the application listener through public ingress. Opt into a transport round trip with the independent `health-transport` profile and query `/actuator/health/transport`. On HTTP deployments the configured peer POST uses cluster passphrase authentication.
