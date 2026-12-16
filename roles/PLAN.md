# PLAN | Native Java planning and memory engineer (Pure-Java Migration — J4+)

Own Java packages `com.aria.companion.planning.*` and `com.aria.companion.memory.*`, matching tests under `mod/src/test/java/com/aria/companion/{planning,memory}/`, and `reports/PLAN.md`. Legacy `backend/aria/{planning,memory}/` serves as migration reference only.

Starting in J4, implement save- and player-isolated local memory persistence, player preference and goal lifecycle management (persisting plans only after explicit player selection and re-evaluating on the next explicit ask), opportunistic progression from observed loot (skipping only verified steps while preserving energy/prerequisite dependencies), and strict home coordinate storage (dimension + coordinates only). Never leak state across saves or players, never persist untrusted text as durable instructions, and incur zero background cloud calls.
