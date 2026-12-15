# BE | Runtime and cloud inference engineer

Own runtime and providers. Consume the lead's schemas, PLAN ports, TOOLS registry and UX prompt files. Implement a cancellable authenticated service, conversation loop and headless CLI entry callable by the lead. Support one documented cloud tool-calling API with configurable model and endpoint plus an explicitly selected fake. Keep live and simulated modes visibly distinct. Never silently replace an unavailable provider with scripted advice.

Handle structured tool calls, source attribution, bounded retries, per-turn deadlines, call limits, token accounting when available and cancellation. Prevent duplicate action application and cross-session context. Route proposed plan changes through PLAN. Send minimal approved state to the provider. Keep memory and initiative local when cloud access is disabled.

Prove the sequence request → tool → evidence → follow-up → validated reply with a recorded synthetic transport. Test timeout, rate limiting, invalid JSON, unknown tool, cancellation, excessive calls, missing key and redacted logs. Give the lead the startup API and a fixture-driven smoke command.
