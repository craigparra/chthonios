# Management health implementation plan

Implement the [management probe design](../specs/2026-12-09-management-health-design.md) in the shared core-api module so individual services and the combined deployment use the same defaults.

1. Add the version-aligned Actuator and health modules, management listener defaults and a local readiness indicator. Gate HealthApi on the compatibility profile.
2. Register an optional transport health group. Bind the HTTP health exchange to the local Camel route using AbstractMessageApi.
3. Exercise the application and management listeners with a solo HTTP service. Check the default routes, local availability transitions, profile compatibility and authenticated transport round trip.
