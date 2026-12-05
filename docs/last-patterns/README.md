# STS Last Patterns Strategy

Documented in the Field Guide (in-app chapter 12, PDF page 16). Not wired into the live UI.

- `STS_LAST_PATTERNS_STRATEGY.original.js` — module exactly as supplied (v1.0).
- `STS_LAST_PATTERNS_STRATEGY.js` — v1.0.1, the version the guide describes.

v1.0.1 changes (the original could never reach its own HIGH_CAUTION state):
1. Consecutive same-colour rounds merge into one group, so the final "3 BLUE" group is matched as "3 or more".
2. The 4-Blue follow-up is the same Blue run, so HIGH_CAUTION needs a final run of 3 + 4 = 7.

History must be passed oldest to newest.
