#!/usr/bin/env python3
"""Live free-provider code-generation proof using an independent bounded interpreter.

Never import, compile, exec or launch provider-generated Python. Only the
arithmetic function grammar below is interpreted; trusted tests are fixed here.
"""
from __future__ import annotations

import ast
import json
import sys
from pathlib import Path

SYSTEM = (
    "Return exactly one JSON object with a single code string containing Python source. "
    "Define only safe_div(a, b), no annotations, imports, calls or assignments. "
    "Return None when b is zero, otherwise a / b. Use if/return or a conditional expression. "
    "Use only a, b, None, integer zero, equality or inequality, not, and division in expressions. "
    "No docstrings, comments outside the function, type hints, extra functions or Markdown. "
    "The JSON code value must contain escaped newlines and complete valid Python."
)
TASK = "Implement safe_div(a, b) according to the specification. Return JSON with the code key."

# Exact permitted node types: no attributes, calls, indexing, loops, imports,
# comprehensions, decorators, default values or arbitrary statement execution.
NODES = {
    ast.Module, ast.FunctionDef, ast.arguments, ast.arg, ast.Return, ast.If,
    ast.IfExp, ast.Compare, ast.Eq, ast.NotEq, ast.Name, ast.Load, ast.Constant,
    ast.BinOp, ast.Div, ast.UnaryOp, ast.Not,
}


def expression(node, a, b):
    if type(node) is ast.Name and node.id in {"a", "b"}:
        return a if node.id == "a" else b
    if type(node) is ast.Constant and (node.value is None or
            type(node.value) is int and node.value == 0):
        return node.value
    if type(node) is ast.UnaryOp and type(node.op) is ast.Not:
        return not expression(node.operand, a, b)
    if type(node) is ast.Compare and len(node.ops) == len(node.comparators) == 1:
        left, right = expression(node.left, a, b), expression(node.comparators[0], a, b)
        if type(node.ops[0]) is ast.Eq:
            return left == right
        if type(node.ops[0]) is ast.NotEq:
            return left != right
    if type(node) is ast.IfExp:
        return expression(node.body if expression(node.test, a, b) else node.orelse, a, b)
    if type(node) is ast.BinOp and type(node.op) is ast.Div:
        return expression(node.left, a, b) / expression(node.right, a, b)
    raise ValueError("Unsupported expression")


def statements(nodes, a, b):
    for node in nodes:
        if type(node) is ast.Return and node.value is not None:
            return True, expression(node.value, a, b)
        if type(node) is ast.If:
            found, value = statements(node.body if expression(node.test, a, b) else node.orelse, a, b)
            if found:
                return found, value
        else:
            raise ValueError("Unsupported statement")
    return False, None


def generated_code_failure(raw: str):
    """Return a fixed failure category or None. Never expose provider text."""
    try:
        if not isinstance(raw, str) or len(raw.encode()) > 8000:
            return "RESPONSE_SIZE_OR_TYPE"
        text = raw.strip()
        if text.startswith("```json") and text.endswith("```"):
            text = text[7:-3].strip()
        payload = json.loads(text)
        if not isinstance(payload, dict) or set(payload) != {"code"}:
            return "JSON_SCHEMA"
        code = payload["code"]
        if not isinstance(code, str) or len(code.encode()) > 2000:
            return "SOURCE_SIZE_OR_TYPE"
        tree = ast.parse(code)
        nodes = list(ast.walk(tree))
        if len(nodes) > 80 or any(type(n) not in NODES for n in nodes):
            return "AST_NODE_NOT_ALLOWED"
        if len(tree.body) != 1 or type(tree.body[0]) is not ast.FunctionDef:
            return "FUNCTION_SHAPE"
        fn = tree.body[0]
        args = fn.args
        if (fn.name != "safe_div" or fn.decorator_list or fn.returns or fn.type_comment or
                getattr(fn, "type_params", []) or args.posonlyargs or args.kwonlyargs or
                args.vararg or args.kwarg or args.defaults or args.kw_defaults or
                [arg.arg for arg in args.args] != ["a", "b"] or
                any(arg.annotation for arg in args.args)):
            return "FUNCTION_SIGNATURE"
        if any(type(n) is ast.Name and n.id not in {"a", "b"} for n in nodes):
            return "UNKNOWN_IDENTIFIER"
        if any(type(n) is ast.Constant and not (n.value is None or type(n.value) is int and n.value == 0) for n in nodes):
            return "UNSUPPORTED_LITERAL"
        for a, b in ((8, 2), (7, 2), (3, 0), (0, 0), (-9, 3), (9, -3),
                     (-9, -3), (0, 7), (1.25, 0.5), (123456, 17)):
            found, actual = statements(fn.body, a, b)
            expected = None if b == 0 else a / b
            if not found or type(actual) is not type(expected) or actual != expected:
                return "INDEPENDENT_CASE_MISMATCH"
        return None
    except json.JSONDecodeError:
        return "INVALID_JSON"
    except SyntaxError:
        return "INVALID_PYTHON_SYNTAX"
    except (ValueError, TypeError, ArithmeticError, RecursionError, OverflowError):
        return "PARSE_OR_EVALUATION_ERROR"


def verify_generated_code(raw: str) -> bool:
    """Validate the entire AST, then check unseen fixed cases; no model-authored tests."""
    return generated_code_failure(raw) is None


def run_failover_once(transport=None, *, force_nvidia=False, clock=None):
    """Test-only fault injection; at most one real inference per backup gateway.

    Use the actual router and catalogue discovery. Never send an inference to
    AIHubMix, mutate production state, or execute provider-authored code.
    """
    import urllib.error
    from tools.evo.coding_network import (
        CodingBlocked, CodingDisabled, CodingNetwork, PROVIDERS_BY_SLUG,
        UrllibTransport, PROBE_OUTPUT_TOKENS,
    )

    endpoints = {
        p.base_url.rstrip("/") + "/chat/completions": p.slug
        for p in PROVIDERS_BY_SLUG.values()
    }
    delegate = transport if transport is not None else UrllibTransport()

    class LimitedFailoverTransport:
        def __init__(self):
            self.simulated = 0
            self.simulated_kilo = 0
            self.forwarded = {"kilo": 0, "nvidia_nim": 0}

        def get_json(self, url, headers, timeout):
            return delegate.get_json(url, headers, timeout)

        def post_json(self, url, headers, payload, timeout):
            slug = endpoints.get(url)
            if slug == "aihubmix":
                self.simulated += 1
                raise urllib.error.HTTPError(url, 429, "Simulated rate limit",
                                             {"Retry-After": "60"}, None)
            if force_nvidia and slug == "kilo":
                self.simulated_kilo += 1
                raise urllib.error.HTTPError(url, 429, "Simulated backup rate limit",
                                             {"Retry-After": "60"}, None)
            if slug not in self.forwarded or self.forwarded[slug] >= 1:
                raise OSError("Test inference budget exhausted")
            self.forwarded[slug] += 1
            return delegate.post_json(url, headers, payload, timeout)

    # Observe the real router's cooldown immediately after the injected 429.
    # A slow successful fallback may legitimately outlast Retry-After.
    observed_cooldowns = {}

    class ObservedCodingNetwork(CodingNetwork):
        def _record_http_failure(self, provider, status, retry_after):
            super()._record_http_failure(provider, status, retry_after)
            if status == 429 and provider.slug in ("aihubmix", "kilo"):
                observed_cooldowns[provider.slug] = (
                    not self.quota.can_spend(provider, self.clock())
                    and not self.health.available(provider, self.clock())
                )

    limited = LimitedFailoverTransport()
    clock_args = {"clock": clock} if clock is not None else {}
    network = ObservedCodingNetwork(transport=limited, timeout_sec=45, **clock_args)
    attempts = []
    response = None
    try:
        response = network.generate(
            SYSTEM, TASK, temperature=0.0, max_output_tokens=PROBE_OUTPUT_TOKENS,
            response_validator=verify_generated_code, attempt_log=attempts,
        )
    except (CodingBlocked, CodingDisabled):
        pass

    primary = PROVIDERS_BY_SLUG["aihubmix"]
    injected_first = bool(attempts and attempts[0].get("provider") == primary.slug
                          and attempts[0].get("http_status") == 429
                          and limited.simulated == 1)
    cooldown = observed_cooldowns.get(primary.slug, False)
    verified = bool(response is not None and injected_first and cooldown
                    and response.provider in limited.forwarded
                    and limited.forwarded[response.provider] == 1
                    and verify_generated_code(response.text))
    kilo_cooldown = observed_cooldowns.get("kilo", False)
    if force_nvidia:
        verified = bool(verified and response.provider == "nvidia_nim"
                        and limited.simulated_kilo == 1 and kilo_cooldown
                        and limited.forwarded["kilo"] == 0
                        and len(attempts) == 3
                        and attempts[1].get("provider") == "kilo"
                        and attempts[1].get("http_status") == 429)
    report = {
        "test": ("simulated_aihubmix_kilo_429_live_nvidia_failover" if force_nvidia
                 else "simulated_aihubmix_429_live_failover"),
        "simulated_kilo_429": limited.simulated_kilo,
        "kilo_cooldown_active": kilo_cooldown,
        "status": "LIVE_FAILOVER_OK" if verified else "FAILOVER_NOT_VERIFIED",
        "simulated_primary_429": limited.simulated,
        "primary_cooldown_active": cooldown,
        "cooldown_observation": "immediately_after_http_429",
        "primary_cooldown_active_at_completion": not network.quota.can_spend(primary, network.clock()),
        "kilo_cooldown_active_at_completion": not network.quota.can_spend(PROVIDERS_BY_SLUG["kilo"], network.clock()),
        "primary_real_inference_requests": 0,
        "backup_real_inference_requests": limited.forwarded,
        "coding_cases_verified": verified,
        "attempts": attempts,
    }
    if response is not None:
        report.update(provider=response.provider, model_used=response.model_used,
                      latency_ms=response.latency_ms)
    return report


if __name__ == "__main__":
    # Retain the standalone entry point, using the same single-request live probe.
    sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
    if sys.argv[1:] in (["--failover-once"], ["--failover-nvidia-once"]):
        report = run_failover_once(force_nvidia=sys.argv[1] == "--failover-nvidia-once")
        print(json.dumps(report, indent=2))
        sys.exit(0 if report["coding_cases_verified"] else 1)
    from tools.evo.coding_network import main
    sys.argv = [sys.argv[0], "--probe-all", "--coding-e2e"]
    main()
