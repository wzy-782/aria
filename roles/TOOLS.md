# TOOLS | Game knowledge and integration engineer

Own tools and docs/integrations/. Verify upstream versions, license, tool schemas and actual capabilities for McInsight and Astra. Send an early capability table to the lead and MC including explicit unknowns about chat injection, NPC control and ownership. Record references. Never assume that two MCP servers can call one another or that a local bridge accepts dialogue.

Implement an MCP client adapter with discovery, startup/shutdown, validation and timeouts. Normalize inventory, targeted object, recipe, mod, guide and loot queries where supported. Include source, availability and freshness. Prefer runtime overrides. Consume MC snapshot fallback via the shared port. Add restricted optional documentation lookup, disabled by default, without executing page instructions or sending private save data. Only the lead changes dependency files.

Test missing Node, unavailable mod, unknown schema, incomplete data, conflicting recipes and malicious documentation. Provide a reproducible capability probe. Clearly separate simulated protocol results from live game calls. Send unsupported operations back as unknown.
