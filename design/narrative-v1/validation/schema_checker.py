"""Pure-Python JSON Schema Draft 2020-12 validator (stdlib only).

Designed for Aria narrative-v1 offline validation without external pip packages.
Supports:
  - $schema, $id, $defs / definitions, $anchor, $ref (local & sibling files)
  - Draft 2020-12 sibling keywords alongside $ref
  - Boolean schemas (true / false)
  - allOf, anyOf, oneOf, not, if / then / else
  - type, enum, const
  - string: minLength, maxLength, pattern
  - number/integer: minimum, maximum, exclusiveMinimum, exclusiveMaximum, multipleOf
  - array: prefixItems, items, contains, minContains, maxContains, minItems, maxItems, uniqueItems, unevaluatedItems
  - object: required, properties, patternProperties, additionalProperties, propertyNames,
            minProperties, maxProperties, dependentRequired, dependentSchemas, unevaluatedProperties
"""

from __future__ import annotations

import json
import math
import re
from dataclasses import dataclass, field
from decimal import Decimal, InvalidOperation
from pathlib import Path
from typing import Any
from urllib.parse import unquote, urljoin, urldefrag

DRAFT_2020_12_URI = "https://json-schema.org/draft/2020-12/schema"
MAX_VALIDATION_DEPTH = 64


@dataclass(frozen=True)
class ValidationError:
    """Single structured schema validation failure."""

    path: str
    schema_path: str
    keyword: str
    message: str
    file: str = ""

    def to_dict(self) -> dict[str, str]:
        return {
            "file": self.file,
            "path": self.path,
            "schema_path": self.schema_path,
            "keyword": self.keyword,
            "message": self.message,
        }


def json_equal(a: Any, b: Any) -> bool:
    """JSON-spec equality where booleans never equal integers (True != 1)."""
    if isinstance(a, bool) or isinstance(b, bool):
        return isinstance(a, bool) and isinstance(b, bool) and a is b
    if isinstance(a, (int, float)) and isinstance(b, (int, float)):
        return a == b
    if type(a) is not type(b):
        return False
    if isinstance(a, list):
        return len(a) == len(b) and all(json_equal(x, y) for x, y in zip(a, b))
    if isinstance(a, dict):
        if a.keys() != b.keys():
            return False
        return all(json_equal(a[k], b[k]) for k in a)
    return a == b


def is_json_type(instance: Any, expected_type: str) -> bool:
    """Check Draft 2020-12 JSON primitive/composite types."""
    if expected_type == "null":
        return instance is None
    if expected_type == "boolean":
        return isinstance(instance, bool)
    if expected_type == "integer":
        if isinstance(instance, bool):
            return False
        if isinstance(instance, int):
            return True
        if isinstance(instance, float):
            return math.isfinite(instance) and instance.is_integer()
        return False
    if expected_type == "number":
        if isinstance(instance, bool):
            return False
        if isinstance(instance, int):
            return True
        if isinstance(instance, float):
            return math.isfinite(instance)
        return False
    if expected_type == "string":
        return isinstance(instance, str)
    if expected_type == "array":
        return isinstance(instance, list)
    if expected_type == "object":
        return isinstance(instance, dict)
    return False


def _decode_pointer_segment(segment: str) -> str:
    return unquote(segment).replace("~1", "/").replace("~0", "~")


def resolve_json_pointer(doc: Any, pointer: str) -> Any:
    """Resolve an RFC 6901 JSON pointer (e.g. '' or '/$defs/record_id')."""
    if pointer in ("", "#"):
        return doc
    if pointer.startswith("#"):
        pointer = pointer[1:]
    if not pointer:
        return doc
    if not pointer.startswith("/"):
        raise KeyError(f"Invalid JSON pointer (must start with '/'): {pointer!r}")

    current = doc
    for raw_seg in pointer.split("/")[1:]:
        seg = _decode_pointer_segment(raw_seg)
        if isinstance(current, dict):
            if seg not in current:
                raise KeyError(f"Pointer segment {seg!r} not found in object")
            current = current[seg]
        elif isinstance(current, list):
            try:
                idx = int(seg)
            except ValueError as exc:
                raise KeyError(f"Pointer segment {seg!r} is not a valid list index") from exc
            if idx < 0 or idx >= len(current):
                raise KeyError(f"List index {idx} out of range")
            current = current[idx]
        else:
            raise KeyError(f"Cannot traverse segment {seg!r} through scalar {type(current).__name__}")
    return current


@dataclass
class LoadedSchema:
    """Represents a loaded schema document with its canonical URI and anchors."""

    uri: str
    path: Path | None
    document: dict[str, Any] | bool
    anchors: dict[str, Any] = field(default_factory=dict)


class SchemaRegistry:
    """Loads, indexes, and resolves sibling and local Draft 2020-12 JSON Schemas."""

    def __init__(self, schema_dir: Path | None = None) -> None:
        self._by_uri: dict[str, LoadedSchema] = {}
        self._by_path: dict[Path, LoadedSchema] = {}
        self._by_name: dict[str, LoadedSchema] = {}
        self._regex_cache: dict[str, re.Pattern[str]] = {}
        self.schema_dir: Path | None = schema_dir.resolve() if schema_dir else None
        if self.schema_dir and self.schema_dir.exists():
            self.load_directory(self.schema_dir)

    def load_directory(self, directory: Path) -> list[LoadedSchema]:
        loaded: list[LoadedSchema] = []
        directory = directory.resolve()
        for path in sorted(directory.glob("*.json")):
            if path.name.endswith(".schema.json"):
                loaded.append(self.load_file(path))
        return loaded

    def load_file(self, path: Path) -> LoadedSchema:
        resolved = path.resolve()
        if resolved in self._by_path:
            return self._by_path[resolved]
        with resolved.open("r", encoding="utf-8") as fh:
            doc = json.load(fh)
        return self.register_document(doc, path=resolved)

    def register_document(
        self,
        doc: dict[str, Any] | bool,
        path: Path | None = None,
        uri: str | None = None,
    ) -> LoadedSchema:
        doc_id = doc.get("$id") if isinstance(doc, dict) else None
        if uri is None:
            if isinstance(doc_id, str) and doc_id:
                uri = doc_id
            elif path is not None:
                uri = path.resolve().as_uri()
            else:
                uri = f"urn:aria:inline:{id(doc)}"

        anchors: dict[str, Any] = {}
        if isinstance(doc, dict):
            self._collect_anchors(doc, anchors)

        loaded = LoadedSchema(uri=uri, path=path.resolve() if path else None, document=doc, anchors=anchors)
        self._by_uri[uri] = loaded
        if isinstance(doc_id, str) and doc_id:
            self._by_uri[doc_id] = loaded
            # Also register basename of $id if it looks like a filename URI
            base_name = doc_id.rsplit("/", 1)[-1]
            if base_name and base_name not in self._by_name:
                self._by_name[base_name] = loaded
        if path is not None:
            resolved = path.resolve()
            self._by_path[resolved] = loaded
            self._by_uri[resolved.as_uri()] = loaded
            self._by_name[resolved.name] = loaded
        return loaded

    def _collect_anchors(self, node: Any, anchors: dict[str, Any]) -> None:
        if isinstance(node, dict):
            anchor = node.get("$anchor")
            if isinstance(anchor, str) and anchor:
                anchors[anchor] = node
            for value in node.values():
                self._collect_anchors(value, anchors)
        elif isinstance(node, list):
            for item in node:
                self._collect_anchors(item, anchors)

    def get_schema_by_name(self, filename: str) -> LoadedSchema | None:
        if filename in self._by_name:
            return self._by_name[filename]
        if self.schema_dir:
            candidate = (self.schema_dir / filename).resolve()
            if candidate.exists():
                return self.load_file(candidate)
        return None

    def list_schemas(self) -> list[LoadedSchema]:
        seen: set[int] = set()
        result: list[LoadedSchema] = []
        for loaded in self._by_path.values():
            if id(loaded) not in seen:
                seen.add(id(loaded))
                result.append(loaded)
        for loaded in self._by_uri.values():
            if id(loaded) not in seen:
                seen.add(id(loaded))
                result.append(loaded)
        return result

    def compile_regex(self, pattern: str) -> re.Pattern[str]:
        compiled = self._regex_cache.get(pattern)
        if compiled is None:
            compiled = re.compile(pattern)
            self._regex_cache[pattern] = compiled
        return compiled

    def resolve_ref(self, ref: str, current_doc: LoadedSchema) -> tuple[LoadedSchema, Any, str]:
        """Resolve local or sibling $ref returning (target_doc, target_schema, canonical_key)."""
        base_part, fragment = urldefrag(ref)
        if not base_part:
            target_doc = current_doc
        else:
            target_doc = self._resolve_document_uri(base_part, current_doc)

        if not fragment:
            return target_doc, target_doc.document, f"{target_doc.uri}#"

        if fragment.startswith("/"):
            target_schema = resolve_json_pointer(target_doc.document, fragment)
            return target_doc, target_schema, f"{target_doc.uri}#{fragment}"

        # Plain-name $anchor fragment
        if fragment in target_doc.anchors:
            return target_doc, target_doc.anchors[fragment], f"{target_doc.uri}#{fragment}"

        raise KeyError(f"Unresolved fragment #{fragment} in schema {target_doc.uri}")

    def _resolve_document_uri(self, ref_uri: str, current_doc: LoadedSchema) -> LoadedSchema:
        # 1. Exact URI match
        if ref_uri in self._by_uri:
            return self._by_uri[ref_uri]

        # 2. Joined URI against current document's $id / URI
        joined = urljoin(current_doc.uri, ref_uri)
        if joined in self._by_uri:
            return self._by_uri[joined]

        # 3. Relative filesystem path from current document's directory
        if current_doc.path is not None:
            rel_path = (current_doc.path.parent / ref_uri).resolve()
            if rel_path in self._by_path:
                return self._by_path[rel_path]
            if rel_path.exists() and rel_path.is_file():
                return self.load_file(rel_path)

        # 4. Relative path from schema_dir
        if self.schema_dir is not None:
            dir_path = (self.schema_dir / ref_uri).resolve()
            if dir_path in self._by_path:
                return self._by_path[dir_path]
            if dir_path.exists() and dir_path.is_file():
                return self.load_file(dir_path)

        # 5. Basename fallback (e.g. "common.schema.json")
        base_name = ref_uri.rsplit("/", 1)[-1]
        if base_name in self._by_name:
            return self._by_name[base_name]

        raise FileNotFoundError(
            f"Cannot resolve schema reference {ref_uri!r} from {current_doc.uri}"
        )


class Draft202012Validator:
    """Validates JSON instances against a LoadedSchema using SchemaRegistry."""

    def __init__(self, registry: SchemaRegistry) -> None:
        self.registry = registry

    def validate(
        self,
        instance: Any,
        schema: LoadedSchema,
        file_label: str = "",
    ) -> list[ValidationError]:
        errors, _, _ = self._validate_node(
            instance=instance,
            schema=schema.document,
            current_doc=schema,
            instance_path="$",
            schema_path="#",
            file_label=file_label,
            active_refs=frozenset(),
            depth=0,
        )
        return errors

    def verify_schema_integrity(self, schema: LoadedSchema) -> list[ValidationError]:
        """Static self-check: verify all $refs resolve and all regex patterns compile."""
        errors: list[ValidationError] = []
        file_label = str(schema.path) if schema.path else schema.uri

        if isinstance(schema.document, dict):
            declared = schema.document.get("$schema")
            if declared is not None and "2020-12" not in str(declared):
                errors.append(
                    ValidationError(
                        path="$",
                        schema_path="#/$schema",
                        keyword="$schema",
                        message=f"Expected Draft 2020-12 $schema URI, found {declared!r}",
                        file=file_label,
                    )
                )

        def walk(node: Any, spath: str) -> None:
            if isinstance(node, dict):
                if "$ref" in node and isinstance(node["$ref"], str):
                    ref_val = node["$ref"]
                    try:
                        self.registry.resolve_ref(ref_val, schema)
                    except Exception as exc:  # noqa: BLE001
                        errors.append(
                            ValidationError(
                                path="$",
                                schema_path=f"{spath}/$ref",
                                keyword="$ref",
                                message=f"Broken schema $ref {ref_val!r}: {exc}",
                                file=file_label,
                            )
                        )
                if "pattern" in node and isinstance(node["pattern"], str):
                    try:
                        self.registry.compile_regex(node["pattern"])
                    except re.error as exc:
                        errors.append(
                            ValidationError(
                                path="$",
                                schema_path=f"{spath}/pattern",
                                keyword="pattern",
                                message=f"Invalid regex {node['pattern']!r}: {exc}",
                                file=file_label,
                            )
                        )
                if "patternProperties" in node and isinstance(node["patternProperties"], dict):
                    for pat, sub in node["patternProperties"].items():
                        try:
                            self.registry.compile_regex(pat)
                        except re.error as exc:
                            errors.append(
                                ValidationError(
                                    path="$",
                                    schema_path=f"{spath}/patternProperties/{pat}",
                                    keyword="patternProperties",
                                    message=f"Invalid patternProperties regex {pat!r}: {exc}",
                                    file=file_label,
                                )
                            )
                        walk(sub, f"{spath}/patternProperties/{pat}")

                for key, val in node.items():
                    if key in ("const", "enum", "examples", "default", "patternProperties"):
                        continue
                    walk(val, f"{spath}/{key}")
            elif isinstance(node, list):
                for idx, item in enumerate(node):
                    walk(item, f"{spath}/{idx}")

        walk(schema.document, "#")
        return errors

    def _validate_node(
        self,
        instance: Any,
        schema: Any,
        current_doc: LoadedSchema,
        instance_path: str,
        schema_path: str,
        file_label: str,
        active_refs: frozenset[tuple[int, str]],
        depth: int,
    ) -> tuple[list[ValidationError], set[str], set[int]]:
        """Return (errors, evaluated_object_props, evaluated_array_indices)."""
        if depth > MAX_VALIDATION_DEPTH:
            return (
                [
                    ValidationError(
                        path=instance_path,
                        schema_path=schema_path,
                        keyword="$ref",
                        message=f"Maximum schema validation depth ({MAX_VALIDATION_DEPTH}) exceeded",
                        file=file_label,
                    )
                ],
                set(),
                set(),
            )

        # Boolean schemas
        if isinstance(schema, bool):
            if schema:
                eval_props = set(instance.keys()) if isinstance(instance, dict) else set()
                eval_items = set(range(len(instance))) if isinstance(instance, list) else set()
                return [], eval_props, eval_items
            return (
                [
                    ValidationError(
                        path=instance_path,
                        schema_path=schema_path,
                        keyword="false",
                        message=f"Value disallowed by boolean false schema at {instance_path}",
                        file=file_label,
                    )
                ],
                set(),
                set(),
            )

        if not isinstance(schema, dict):
            return (
                [
                    ValidationError(
                        path=instance_path,
                        schema_path=schema_path,
                        keyword="schema",
                        message=f"Schema node must be object or boolean, got {type(schema).__name__}",
                        file=file_label,
                    )
                ],
                set(),
                set(),
            )

        errors: list[ValidationError] = []
        eval_props: set[str] = set()
        eval_items: set[int] = set()

        # 1. $ref (Draft 2020-12: evaluate $ref AND sibling keywords)
        if "$ref" in schema:
            ref_str = schema["$ref"]
            try:
                target_doc, target_schema, ref_key = self.registry.resolve_ref(ref_str, current_doc)
            except Exception as exc:  # noqa: BLE001
                errors.append(
                    ValidationError(
                        path=instance_path,
                        schema_path=f"{schema_path}/$ref",
                        keyword="$ref",
                        message=f"Failed to resolve $ref {ref_str!r}: {exc}",
                        file=file_label,
                    )
                )
            else:
                cycle_token = (id(instance), ref_key)
                if cycle_token not in active_refs:
                    ref_errs, ref_props, ref_items = self._validate_node(
                        instance=instance,
                        schema=target_schema,
                        current_doc=target_doc,
                        instance_path=instance_path,
                        schema_path=f"{schema_path}/$ref({ref_str})",
                        file_label=file_label,
                        active_refs=active_refs | {cycle_token},
                        depth=depth + 1,
                    )
                    errors.extend(ref_errs)
                    if not ref_errs:
                        eval_props.update(ref_props)
                        eval_items.update(ref_items)

        # 2. type
        if "type" in schema:
            allowed_types = schema["type"]
            if isinstance(allowed_types, str):
                allowed_types = [allowed_types]
            if not any(is_json_type(instance, t) for t in allowed_types):
                errors.append(
                    ValidationError(
                        path=instance_path,
                        schema_path=f"{schema_path}/type",
                        keyword="type",
                        message=(
                            f"Expected type {allowed_types!r}, got {type(instance).__name__} "
                            f"({instance!r})"
                        ),
                        file=file_label,
                    )
                )

        # 3. enum
        if "enum" in schema:
            allowed_vals = schema["enum"]
            if not any(json_equal(instance, candidate) for candidate in allowed_vals):
                errors.append(
                    ValidationError(
                        path=instance_path,
                        schema_path=f"{schema_path}/enum",
                        keyword="enum",
                        message=f"Value {instance!r} is not in allowed enum {allowed_vals!r}",
                        file=file_label,
                    )
                )

        # 4. const
        if "const" in schema:
            expected_val = schema["const"]
            if not json_equal(instance, expected_val):
                errors.append(
                    ValidationError(
                        path=instance_path,
                        schema_path=f"{schema_path}/const",
                        keyword="const",
                        message=f"Value {instance!r} does not equal const {expected_val!r}",
                        file=file_label,
                    )
                )

        # 5. String constraints
        if isinstance(instance, str):
            if "minLength" in schema and len(instance) < schema["minLength"]:
                errors.append(
                    ValidationError(
                        path=instance_path,
                        schema_path=f"{schema_path}/minLength",
                        keyword="minLength",
                        message=f"String length {len(instance)} < minLength {schema['minLength']}",
                        file=file_label,
                    )
                )
            if "maxLength" in schema and len(instance) > schema["maxLength"]:
                errors.append(
                    ValidationError(
                        path=instance_path,
                        schema_path=f"{schema_path}/maxLength",
                        keyword="maxLength",
                        message=f"String length {len(instance)} > maxLength {schema['maxLength']}",
                        file=file_label,
                    )
                )
            if "pattern" in schema:
                pat = schema["pattern"]
                try:
                    regex = self.registry.compile_regex(pat)
                except re.error as exc:
                    errors.append(
                        ValidationError(
                            path=instance_path,
                            schema_path=f"{schema_path}/pattern",
                            keyword="pattern",
                            message=f"Invalid schema regex {pat!r}: {exc}",
                            file=file_label,
                        )
                    )
                else:
                    if regex.search(instance) is None:
                        errors.append(
                            ValidationError(
                                path=instance_path,
                                schema_path=f"{schema_path}/pattern",
                                keyword="pattern",
                                message=f"String {instance!r} does not match pattern {pat!r}",
                                file=file_label,
                            )
                        )

        # 6. Numeric constraints
        if isinstance(instance, (int, float)) and not isinstance(instance, bool):
            if "minimum" in schema and instance < schema["minimum"]:
                errors.append(
                    ValidationError(
                        path=instance_path,
                        schema_path=f"{schema_path}/minimum",
                        keyword="minimum",
                        message=f"Value {instance} < minimum {schema['minimum']}",
                        file=file_label,
                    )
                )
            if "maximum" in schema and instance > schema["maximum"]:
                errors.append(
                    ValidationError(
                        path=instance_path,
                        schema_path=f"{schema_path}/maximum",
                        keyword="maximum",
                        message=f"Value {instance} > maximum {schema['maximum']}",
                        file=file_label,
                    )
                )
            if "exclusiveMinimum" in schema and instance <= schema["exclusiveMinimum"]:
                errors.append(
                    ValidationError(
                        path=instance_path,
                        schema_path=f"{schema_path}/exclusiveMinimum",
                        keyword="exclusiveMinimum",
                        message=f"Value {instance} <= exclusiveMinimum {schema['exclusiveMinimum']}",
                        file=file_label,
                    )
                )
            if "exclusiveMaximum" in schema and instance >= schema["exclusiveMaximum"]:
                errors.append(
                    ValidationError(
                        path=instance_path,
                        schema_path=f"{schema_path}/exclusiveMaximum",
                        keyword="exclusiveMaximum",
                        message=f"Value {instance} >= exclusiveMaximum {schema['exclusiveMaximum']}",
                        file=file_label,
                    )
                )
            if "multipleOf" in schema:
                divisor = schema["multipleOf"]
                try:
                    rem = Decimal(str(instance)) % Decimal(str(divisor))
                    if rem != 0:
                        errors.append(
                            ValidationError(
                                path=instance_path,
                                schema_path=f"{schema_path}/multipleOf",
                                keyword="multipleOf",
                                message=f"Value {instance} is not a multiple of {divisor}",
                                file=file_label,
                            )
                        )
                except (InvalidOperation, ZeroDivisionError):
                    errors.append(
                        ValidationError(
                            path=instance_path,
                            schema_path=f"{schema_path}/multipleOf",
                            keyword="multipleOf",
                            message=f"Invalid multipleOf check: {instance} / {divisor}",
                            file=file_label,
                        )
                    )

        # 7. Array constraints
        if isinstance(instance, list):
            if "minItems" in schema and len(instance) < schema["minItems"]:
                errors.append(
                    ValidationError(
                        path=instance_path,
                        schema_path=f"{schema_path}/minItems",
                        keyword="minItems",
                        message=f"Array length {len(instance)} < minItems {schema['minItems']}",
                        file=file_label,
                    )
                )
            if "maxItems" in schema and len(instance) > schema["maxItems"]:
                errors.append(
                    ValidationError(
                        path=instance_path,
                        schema_path=f"{schema_path}/maxItems",
                        keyword="maxItems",
                        message=f"Array length {len(instance)} > maxItems {schema['maxItems']}",
                        file=file_label,
                    )
                )
            if schema.get("uniqueItems") is True:
                for i in range(len(instance)):
                    for j in range(i + 1, len(instance)):
                        if json_equal(instance[i], instance[j]):
                            errors.append(
                                ValidationError(
                                    path=f"{instance_path}[{j}]",
                                    schema_path=f"{schema_path}/uniqueItems",
                                    keyword="uniqueItems",
                                    message=f"Duplicate array item at index {j} (matches index {i}): {instance[j]!r}",
                                    file=file_label,
                                )
                            )
                            break

            prefix_len = 0
            if "prefixItems" in schema and isinstance(schema["prefixItems"], list):
                prefix_schemas = schema["prefixItems"]
                prefix_len = len(prefix_schemas)
                for idx, subschema in enumerate(prefix_schemas):
                    if idx < len(instance):
                        eval_items.add(idx)
                        sub_errs, _, _ = self._validate_node(
                            instance=instance[idx],
                            schema=subschema,
                            current_doc=current_doc,
                            instance_path=f"{instance_path}[{idx}]",
                            schema_path=f"{schema_path}/prefixItems/{idx}",
                            file_label=file_label,
                            active_refs=active_refs,
                            depth=depth + 1,
                        )
                        errors.extend(sub_errs)

            if "items" in schema:
                item_schema = schema["items"]
                for idx in range(prefix_len, len(instance)):
                    eval_items.add(idx)
                    sub_errs, _, _ = self._validate_node(
                        instance=instance[idx],
                        schema=item_schema,
                        current_doc=current_doc,
                        instance_path=f"{instance_path}[{idx}]",
                        schema_path=f"{schema_path}/items",
                        file_label=file_label,
                        active_refs=active_refs,
                        depth=depth + 1,
                    )
                    errors.extend(sub_errs)

            if "contains" in schema:
                contains_schema = schema["contains"]
                matched_indices: list[int] = []
                for idx, elem in enumerate(instance):
                    sub_errs, _, _ = self._validate_node(
                        instance=elem,
                        schema=contains_schema,
                        current_doc=current_doc,
                        instance_path=f"{instance_path}[{idx}]",
                        schema_path=f"{schema_path}/contains",
                        file_label=file_label,
                        active_refs=active_refs,
                        depth=depth + 1,
                    )
                    if not sub_errs:
                        matched_indices.append(idx)
                        eval_items.add(idx)
                min_contains = schema.get("minContains", 1)
                max_contains = schema.get("maxContains")
                if len(matched_indices) < min_contains:
                    errors.append(
                        ValidationError(
                            path=instance_path,
                            schema_path=f"{schema_path}/contains",
                            keyword="contains",
                            message=f"Expected at least {min_contains} matching item(s), found {len(matched_indices)}",
                            file=file_label,
                        )
                    )
                if max_contains is not None and len(matched_indices) > max_contains:
                    errors.append(
                        ValidationError(
                            path=instance_path,
                            schema_path=f"{schema_path}/maxContains",
                            keyword="maxContains",
                            message=f"Expected at most {max_contains} matching item(s), found {len(matched_indices)}",
                            file=file_label,
                        )
                    )

        # 8. Object constraints
        if isinstance(instance, dict):
            if "minProperties" in schema and len(instance) < schema["minProperties"]:
                errors.append(
                    ValidationError(
                        path=instance_path,
                        schema_path=f"{schema_path}/minProperties",
                        keyword="minProperties",
                        message=f"Object has {len(instance)} properties < minProperties {schema['minProperties']}",
                        file=file_label,
                    )
                )
            if "maxProperties" in schema and len(instance) > schema["maxProperties"]:
                errors.append(
                    ValidationError(
                        path=instance_path,
                        schema_path=f"{schema_path}/maxProperties",
                        keyword="maxProperties",
                        message=f"Object has {len(instance)} properties > maxProperties {schema['maxProperties']}",
                        file=file_label,
                    )
                )
            if "required" in schema:
                for req_key in schema["required"]:
                    if req_key not in instance:
                        errors.append(
                            ValidationError(
                                path=instance_path,
                                schema_path=f"{schema_path}/required",
                                keyword="required",
                                message=f"Missing required property {req_key!r}",
                                file=file_label,
                            )
                        )
            if "dependentRequired" in schema and isinstance(schema["dependentRequired"], dict):
                for trigger_key, req_keys in schema["dependentRequired"].items():
                    if trigger_key in instance:
                        for req_key in req_keys:
                            if req_key not in instance:
                                errors.append(
                                    ValidationError(
                                        path=instance_path,
                                        schema_path=f"{schema_path}/dependentRequired/{trigger_key}",
                                        keyword="dependentRequired",
                                        message=f"Property {trigger_key!r} requires {req_key!r}",
                                        file=file_label,
                                    )
                                )
            if "propertyNames" in schema:
                pname_schema = schema["propertyNames"]
                for key in instance:
                    sub_errs, _, _ = self._validate_node(
                        instance=key,
                        schema=pname_schema,
                        current_doc=current_doc,
                        instance_path=f"{instance_path}.{key}",
                        schema_path=f"{schema_path}/propertyNames",
                        file_label=file_label,
                        active_refs=active_refs,
                        depth=depth + 1,
                    )
                    errors.extend(sub_errs)

            local_matched: set[str] = set()
            props_map = schema.get("properties")
            if isinstance(props_map, dict):
                for prop_name, prop_schema in props_map.items():
                    if prop_name in instance:
                        local_matched.add(prop_name)
                        eval_props.add(prop_name)
                        sub_errs, _, _ = self._validate_node(
                            instance=instance[prop_name],
                            schema=prop_schema,
                            current_doc=current_doc,
                            instance_path=f"{instance_path}.{prop_name}",
                            schema_path=f"{schema_path}/properties/{prop_name}",
                            file_label=file_label,
                            active_refs=active_refs,
                            depth=depth + 1,
                        )
                        errors.extend(sub_errs)

            pat_props = schema.get("patternProperties")
            if isinstance(pat_props, dict):
                for pat, pat_schema in pat_props.items():
                    try:
                        regex = self.registry.compile_regex(pat)
                    except re.error as exc:
                        errors.append(
                            ValidationError(
                                path=instance_path,
                                schema_path=f"{schema_path}/patternProperties/{pat}",
                                keyword="patternProperties",
                                message=f"Invalid patternProperties regex {pat!r}: {exc}",
                                file=file_label,
                            )
                        )
                        continue
                    for prop_name, prop_val in instance.items():
                        if regex.search(prop_name) is not None:
                            local_matched.add(prop_name)
                            eval_props.add(prop_name)
                            sub_errs, _, _ = self._validate_node(
                                instance=prop_val,
                                schema=pat_schema,
                                current_doc=current_doc,
                                instance_path=f"{instance_path}.{prop_name}",
                                schema_path=f"{schema_path}/patternProperties/{pat}",
                                file_label=file_label,
                                active_refs=active_refs,
                                depth=depth + 1,
                            )
                            errors.extend(sub_errs)

            if "additionalProperties" in schema:
                addl_schema = schema["additionalProperties"]
                for prop_name, prop_val in instance.items():
                    if prop_name not in local_matched:
                        if addl_schema is False:
                            errors.append(
                                ValidationError(
                                    path=f"{instance_path}.{prop_name}",
                                    schema_path=f"{schema_path}/additionalProperties",
                                    keyword="additionalProperties",
                                    message=f"Additional property {prop_name!r} is not allowed",
                                    file=file_label,
                                )
                            )
                        elif addl_schema is True:
                            eval_props.add(prop_name)
                        else:
                            eval_props.add(prop_name)
                            sub_errs, _, _ = self._validate_node(
                                instance=prop_val,
                                schema=addl_schema,
                                current_doc=current_doc,
                                instance_path=f"{instance_path}.{prop_name}",
                                schema_path=f"{schema_path}/additionalProperties",
                                file_label=file_label,
                                active_refs=active_refs,
                                depth=depth + 1,
                            )
                            errors.extend(sub_errs)

            if "dependentSchemas" in schema and isinstance(schema["dependentSchemas"], dict):
                for trigger_key, dep_schema in schema["dependentSchemas"].items():
                    if trigger_key in instance:
                        sub_errs, sub_props, sub_items = self._validate_node(
                            instance=instance,
                            schema=dep_schema,
                            current_doc=current_doc,
                            instance_path=instance_path,
                            schema_path=f"{schema_path}/dependentSchemas/{trigger_key}",
                            file_label=file_label,
                            active_refs=active_refs,
                            depth=depth + 1,
                        )
                        errors.extend(sub_errs)
                        if not sub_errs:
                            eval_props.update(sub_props)
                            eval_items.update(sub_items)

        # 9. Combinators: allOf, anyOf, oneOf, not
        if "allOf" in schema and isinstance(schema["allOf"], list):
            for idx, subschema in enumerate(schema["allOf"]):
                sub_errs, sub_props, sub_items = self._validate_node(
                    instance=instance,
                    schema=subschema,
                    current_doc=current_doc,
                    instance_path=instance_path,
                    schema_path=f"{schema_path}/allOf/{idx}",
                    file_label=file_label,
                    active_refs=active_refs,
                    depth=depth + 1,
                )
                errors.extend(sub_errs)
                if not sub_errs:
                    eval_props.update(sub_props)
                    eval_items.update(sub_items)

        if "anyOf" in schema and isinstance(schema["anyOf"], list):
            matched_any = False
            branch_summaries: list[str] = []
            for idx, subschema in enumerate(schema["anyOf"]):
                sub_errs, sub_props, sub_items = self._validate_node(
                    instance=instance,
                    schema=subschema,
                    current_doc=current_doc,
                    instance_path=instance_path,
                    schema_path=f"{schema_path}/anyOf/{idx}",
                    file_label=file_label,
                    active_refs=active_refs,
                    depth=depth + 1,
                )
                if not sub_errs:
                    matched_any = True
                    eval_props.update(sub_props)
                    eval_items.update(sub_items)
                else:
                    branch_summaries.append(f"[{idx}]: {sub_errs[0].message}")
            if not matched_any:
                errors.append(
                    ValidationError(
                        path=instance_path,
                        schema_path=f"{schema_path}/anyOf",
                        keyword="anyOf",
                        message=f"Value matched none of anyOf branches ({'; '.join(branch_summaries[:3])})",
                        file=file_label,
                    )
                )

        if "oneOf" in schema and isinstance(schema["oneOf"], list):
            matched_branches: list[int] = []
            branch_summaries = []
            for idx, subschema in enumerate(schema["oneOf"]):
                sub_errs, sub_props, sub_items = self._validate_node(
                    instance=instance,
                    schema=subschema,
                    current_doc=current_doc,
                    instance_path=instance_path,
                    schema_path=f"{schema_path}/oneOf/{idx}",
                    file_label=file_label,
                    active_refs=active_refs,
                    depth=depth + 1,
                )
                if not sub_errs:
                    matched_branches.append(idx)
                    eval_props.update(sub_props)
                    eval_items.update(sub_items)
                else:
                    branch_summaries.append(f"[{idx}]: {sub_errs[0].message}")
            if len(matched_branches) != 1:
                if len(matched_branches) == 0:
                    detail = f"matched 0 branches ({'; '.join(branch_summaries[:3])})"
                else:
                    detail = f"matched multiple branches {matched_branches}"
                errors.append(
                    ValidationError(
                        path=instance_path,
                        schema_path=f"{schema_path}/oneOf",
                        keyword="oneOf",
                        message=f"Expected exactly 1 oneOf branch match, {detail}",
                        file=file_label,
                    )
                )

        if "not" in schema:
            sub_errs, _, _ = self._validate_node(
                instance=instance,
                schema=schema["not"],
                current_doc=current_doc,
                instance_path=instance_path,
                schema_path=f"{schema_path}/not",
                file_label=file_label,
                active_refs=active_refs,
                depth=depth + 1,
            )
            if not sub_errs:
                errors.append(
                    ValidationError(
                        path=instance_path,
                        schema_path=f"{schema_path}/not",
                        keyword="not",
                        message="Value unexpectedly matched negated 'not' schema",
                        file=file_label,
                    )
                )

        # 10. Conditionals: if / then / else
        if "if" in schema:
            if_errs, if_props, if_items = self._validate_node(
                instance=instance,
                schema=schema["if"],
                current_doc=current_doc,
                instance_path=instance_path,
                schema_path=f"{schema_path}/if",
                file_label=file_label,
                active_refs=active_refs,
                depth=depth + 1,
            )
            if not if_errs:
                eval_props.update(if_props)
                eval_items.update(if_items)
                if "then" in schema:
                    then_errs, then_props, then_items = self._validate_node(
                        instance=instance,
                        schema=schema["then"],
                        current_doc=current_doc,
                        instance_path=instance_path,
                        schema_path=f"{schema_path}/then",
                        file_label=file_label,
                        active_refs=active_refs,
                        depth=depth + 1,
                    )
                    errors.extend(then_errs)
                    if not then_errs:
                        eval_props.update(then_props)
                        eval_items.update(then_items)
            elif "else" in schema:
                else_errs, else_props, else_items = self._validate_node(
                    instance=instance,
                    schema=schema["else"],
                    current_doc=current_doc,
                    instance_path=instance_path,
                    schema_path=f"{schema_path}/else",
                    file_label=file_label,
                    active_refs=active_refs,
                    depth=depth + 1,
                )
                errors.extend(else_errs)
                if not else_errs:
                    eval_props.update(else_props)
                    eval_items.update(else_items)

        # 11. Draft 2020-12 unevaluatedProperties & unevaluatedItems (evaluated last)
        if isinstance(instance, dict) and "unevaluatedProperties" in schema:
            uneval_schema = schema["unevaluatedProperties"]
            for prop_name, prop_val in instance.items():
                if prop_name not in eval_props:
                    if uneval_schema is False:
                        errors.append(
                            ValidationError(
                                path=f"{instance_path}.{prop_name}",
                                schema_path=f"{schema_path}/unevaluatedProperties",
                                keyword="unevaluatedProperties",
                                message=f"Unevaluated property {prop_name!r} is not allowed",
                                file=file_label,
                            )
                        )
                    elif uneval_schema is True:
                        eval_props.add(prop_name)
                    else:
                        eval_props.add(prop_name)
                        sub_errs, _, _ = self._validate_node(
                            instance=prop_val,
                            schema=uneval_schema,
                            current_doc=current_doc,
                            instance_path=f"{instance_path}.{prop_name}",
                            schema_path=f"{schema_path}/unevaluatedProperties",
                            file_label=file_label,
                            active_refs=active_refs,
                            depth=depth + 1,
                        )
                        errors.extend(sub_errs)

        if isinstance(instance, list) and "unevaluatedItems" in schema:
            uneval_item_schema = schema["unevaluatedItems"]
            for idx, elem in enumerate(instance):
                if idx not in eval_items:
                    if uneval_item_schema is False:
                        errors.append(
                            ValidationError(
                                path=f"{instance_path}[{idx}]",
                                schema_path=f"{schema_path}/unevaluatedItems",
                                keyword="unevaluatedItems",
                                message=f"Unevaluated array item at index {idx} is not allowed",
                                file=file_label,
                            )
                        )
                    elif uneval_item_schema is True:
                        eval_items.add(idx)
                    else:
                        eval_items.add(idx)
                        sub_errs, _, _ = self._validate_node(
                            instance=elem,
                            schema=uneval_item_schema,
                            current_doc=current_doc,
                            instance_path=f"{instance_path}[{idx}]",
                            schema_path=f"{schema_path}/unevaluatedItems",
                            file_label=file_label,
                            active_refs=active_refs,
                            depth=depth + 1,
                        )
                        errors.extend(sub_errs)

        return errors, eval_props, eval_items


def validate_json_file(
    data_path: Path,
    schema_name_or_path: str | Path,
    registry: SchemaRegistry,
) -> list[ValidationError]:
    """Validate a single JSON file against a schema registered in SchemaRegistry."""
    data_path = data_path.resolve()
    try:
        with data_path.open("r", encoding="utf-8") as fh:
            instance = json.load(fh)
    except Exception as exc:  # noqa: BLE001
        return [
            ValidationError(
                path="$",
                schema_path="#",
                keyword="json_parse",
                message=f"Failed to parse JSON: {exc}",
                file=str(data_path),
            )
        ]

    if isinstance(schema_name_or_path, Path):
        loaded_schema = registry.load_file(schema_name_or_path)
    else:
        loaded_schema = registry.get_schema_by_name(schema_name_or_path)
        if loaded_schema is None:
            return [
                ValidationError(
                    path="$",
                    schema_path="#",
                    keyword="schema_missing",
                    message=f"Schema {schema_name_or_path!r} not found in {registry.schema_dir}",
                    file=str(data_path),
                )
            ]

    validator = Draft202012Validator(registry)
    return validator.validate(instance, loaded_schema, file_label=str(data_path))
