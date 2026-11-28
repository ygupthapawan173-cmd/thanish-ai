"""Strict normalization of advisory review responses; never convert malformed data into a clean review."""

def parse_findings(answer):
    if isinstance(answer, dict):
        findings = answer.get("findings")
    elif isinstance(answer, list):
        findings = answer
    else:
        raise ValueError("Expected object or list")
    if not isinstance(findings, list):
        raise ValueError("Expected findings list")
    for item in findings:
        if not isinstance(item, dict):
            raise ValueError("Expected finding object")
        if not all(isinstance(item.get(k), str) and item[k].strip() for k in ("severity", "description")):
            raise ValueError("Incomplete finding")
    return [{"severity": item["severity"], "description": item["description"]} for item in findings[:5]]
