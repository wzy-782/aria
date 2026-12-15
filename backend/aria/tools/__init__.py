"""Aria game knowledge tools: McInsight MCP client/adapter, snapshot fallback, and restricted doc lookup."""

from aria.tools.external_docs import (
    DEFAULT_ALLOWED_DOMAINS,
    RestrictedExternalDocLookup,
    SanitizedText,
    detect_private_world_data,
    sanitize_nested_strings,
    sanitize_untrusted_text,
    strip_private_world_data,
    validate_external_url,
)
from aria.tools.mcinsight_adapter import (
    VERIFIED_MCINSIGHT_TOOLS,
    McInsightAdapter,
    extract_mcinsight_recipes,
)
from aria.tools.mcp_client import (
    DEFAULT_MCP_PROTOCOL_VERSION,
    McpCallOutcome,
    McpToolDefinition,
    StdioMcpClient,
    validate_arguments_against_schema,
)
from aria.tools.registry import AriaToolRegistry
from aria.tools.snapshot_fallback import (
    PRECEDENCE_ORDER,
    SOURCE_PRECEDENCE,
    SnapshotFallbackTools,
    annotate_recipe_with_inventory,
    carried_inventory_counts,
    resolve_recipe_precedence,
)

__all__ = [
    "AriaToolRegistry",
    "DEFAULT_ALLOWED_DOMAINS",
    "DEFAULT_MCP_PROTOCOL_VERSION",
    "McInsightAdapter",
    "McpCallOutcome",
    "McpToolDefinition",
    "PRECEDENCE_ORDER",
    "RestrictedExternalDocLookup",
    "SOURCE_PRECEDENCE",
    "SanitizedText",
    "SnapshotFallbackTools",
    "StdioMcpClient",
    "VERIFIED_MCINSIGHT_TOOLS",
    "annotate_recipe_with_inventory",
    "carried_inventory_counts",
    "detect_private_world_data",
    "extract_mcinsight_recipes",
    "resolve_recipe_precedence",
    "sanitize_nested_strings",
    "sanitize_untrusted_text",
    "strip_private_world_data",
    "validate_arguments_against_schema",
    "validate_external_url",
]
