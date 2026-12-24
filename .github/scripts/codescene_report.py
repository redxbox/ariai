"""Markdown summary rendering for CodeScene full-scan artifacts."""

from collections import Counter
from dataclasses import dataclass
from typing import Any

from codescene_common import redact_url_userinfo

Json = Any

COUNT_KEYS = (
    "files",
    "components",
    "commits",
    "issues",
    "author-statistics",
    "branch-statistics",
    "technical-debt",
    "technical-debt-refactoring-targets",
)
SUMMARY_KEYS = ("commits", "entities", "change_entities", "authors_count", "active_authors_count")


@dataclass(frozen=True, kw_only=True)
class ReportData:
    """Inputs for the human-readable index; JSON remains authoritative."""

    analysis: Json
    files: Json | None
    counts: dict[str, int]
    unavailable: list[dict[str, Any]]
    component_index: list[dict[str, Any]]
    scope_preflight: Json = None
    pagination: dict[str, dict[str, Any]] | None = None


def _analysis_header(analysis: Json) -> list[str]:
    return [
        f"# CodeScene full analysis: {analysis.get('name') or analysis.get('id')}",
        "",
        f"- **Analysis ID:** `{analysis.get('id')}`",
        f"- **Project ID:** `{analysis.get('project_id')}`",
        f"- **Analysis time:** {analysis.get('readable_analysis_time') or 'not supplied'}",
        "- **Scope:** full project analysis, not a pull-request delta analysis",
        "",
        "> This Markdown file is a summary. The JSON files contain every field returned by",
        "> each successful API endpoint. See `export-manifest.json` for coverage and hashes.",
        "",
    ]


def _scope_lines(scope_preflight: Json) -> list[str]:
    if not isinstance(scope_preflight, dict):
        return []
    verification = scope_preflight.get("verification")
    scope_labels = {
        "api-verified": "verified for all code via project configuration",
        "user-confirmed": "confirmed manually; API verification was unavailable",
        "disabled": "disabled",
        "unverified": "not verified",
    }
    warning = [
        "> **Scope warning:** the API could not verify that every file was scored;",
        "> the user explicitly confirmed the Full Scan Code Health setting.",
        "",
    ] if verification == "user-confirmed" else []
    return [
        f"- **Full Code Health Scan:** {scope_labels.get(verification, markdown_text(verification))}",
        "",
        *warning,
    ]


def _partial_export_warning(
    unavailable: list[dict[str, Any]],
    incomplete_pagination: list[dict[str, Any]],
) -> list[str]:
    if not unavailable and not incomplete_pagination:
        return []
    return [
        "> **Warning:** one or more API endpoints or pages were unavailable or incomplete.",
        "> This is a partial API export, not a complete one; see `export-manifest.json`",
        "> and the pagination table below for details.",
        "",
    ]


def _report_header(
    analysis: Json,
    scope_preflight: Json,
    unavailable: list[dict[str, Any]],
    incomplete_pagination: list[dict[str, Any]],
) -> list[str]:
    return [
        *_analysis_header(analysis),
        *_scope_lines(scope_preflight),
        *_partial_export_warning(unavailable, incomplete_pagination),
    ]


def _labeled_rows(mapping: Json, labels) -> list[str]:
    return [
        f"| {label} | {markdown_value(mapping[key])} |"
        for key, label in labels
        if key in mapping
    ]


def _report_metrics(analysis: Json) -> list[str]:
    metrics = analysis.get("high_level_metrics") or {}
    metric_labels = {
        "code_health_weighted_average_current": "Average Code Health",
        "hotspots_code_health_now_weighted_average": "Hotspot Code Health",
        "code_health_now_worst_performer": "Worst performer",
        "system_mastery": "System mastery",
        "lines_of_code": "Lines of code",
        "active_developers": "Active developers",
    }
    coverage = analysis.get("code_coverage") or {}
    coverage_labels = (("overall_coverage", "Overall coverage"), ("hotspot_coverage", "Hotspot coverage"))
    return [
        "## High-level metrics",
        "",
        "| Metric | Value |",
        "|---|---:|",
        *_labeled_rows(metrics, metric_labels.items()),
        *_labeled_rows(coverage, coverage_labels),
    ]


def _report_counts(counts: dict[str, int], summary: Json) -> list[str]:
    count_rows = [f"| {key} | {counts[key]} |" for key in COUNT_KEYS if key in counts]
    summary_labels = tuple((key, f"Analysis summary: {key}") for key in SUMMARY_KEYS)
    return [
        "",
        "## Exported record counts",
        "",
        "| Record | Count |",
        "|---|---:|",
        *count_rows,
        *_labeled_rows(summary, summary_labels),
    ]


def _pagination_row(output: str, item: dict[str, Any]) -> str:
    complete = item.get("complete", False) and item.get("exported_page_count") == item.get("max_pages")
    status = "complete" if complete else "INCOMPLETE"
    return (
        f"| `{markdown_text(output)}` "
        f"| {markdown_value(item.get('exported_page_count'))} "
        f"| {markdown_value(item.get('max_pages'))} "
        f"| {markdown_value(item.get('record_count'))} "
        f"| {status} |"
    )


def _report_pagination(pagination: dict[str, dict[str, Any]]) -> list[str]:
    if not pagination:
        return []
    return [
        "",
        "## Paginated exports",
        "",
        "| Output | Pages exported | Max pages | Records | Status |",
        "|---|---:|---:|---:|---|",
        *[_pagination_row(output, item) for output, item in sorted(pagination.items())],
    ]


def _revision_row(revision: dict[str, Any]) -> str:
    return f"| {markdown_text(revision.get('repo'))} | `{markdown_text(revision.get('revision'))}` |"


def _report_revisions(analysis: Json) -> list[str]:
    revisions = analysis.get("analysis_repo_revisions") or []
    if not revisions:
        return []
    return [
        "",
        "## Analyzed revisions",
        "",
        "| Repository | Revision |",
        "|---|---|",
        *[_revision_row(revision) for revision in revisions if isinstance(revision, dict)],
    ]


def _file_summary_row(item: dict[str, Any]) -> str:
    values = (
        markdown_value(item.get(key))
        for key in ("language", "number_of_files", "code", "blank", "comment")
    )
    return "| " + " | ".join(values) + " |"


def _report_file_summary(analysis: Json) -> list[str]:
    file_summary = analysis.get("file_summary") or []
    if not file_summary:
        return []
    return [
        "",
        "## Files by language",
        "",
        "| Language | Files | Code | Blank | Comment |",
        "|---|---:|---:|---:|---:|",
        *[_file_summary_row(item) for item in file_summary if isinstance(item, dict)],
    ]


def _file_health_score(item: Json) -> float | None:
    if not isinstance(item, dict):
        return None
    health = item.get("code_health") or {}
    return numeric(health.get("current_score")) if isinstance(health, dict) else None


def _file_health_sort_key(item: dict[str, Any]):
    change_frequency = numeric(item.get("change_frequency"))
    return (
        _file_health_score(item),
        -change_frequency if change_frequency is not None else 0,
    )


def _file_health_row(item: dict[str, Any]) -> str:
    health = item.get("code_health") or {}
    return (
        f"| `{markdown_text(item.get('path') or item.get('name'))}` "
        f"| {markdown_value(health.get('current_score'))} "
        f"| {markdown_value(item.get('lines_of_code'))} "
        f"| {markdown_value(item.get('number_of_defects'))} "
        f"| {markdown_value(item.get('change_frequency'))} |"
    )


def _report_file_health(files: Json | None) -> list[str]:
    file_items = files.get("files", []) if isinstance(files, dict) else []
    scored_files = [item for item in file_items if _file_health_score(item) is not None]
    scored_files.sort(key=_file_health_sort_key)
    if not scored_files:
        return []
    return [
        "",
        "## Lowest current Code Health scores (up to 25)",
        "",
        "| File | Health | LOC | Defects | Change frequency |",
        "|---|---:|---:|---:|---:|",
        *[_file_health_row(item) for item in scored_files[:25]],
    ]


def _valid_violations(item: Json) -> list[dict[str, Any]]:
    if not isinstance(item, dict):
        return []
    return [
        violation
        for violation in item.get("code_health_rule_violations") or []
        if isinstance(violation, dict)
    ]


def _violation_name_and_count(violation: dict[str, Any]) -> tuple[str, int]:
    name = str(violation.get("code_smell") or "Unknown")
    try:
        amount = int(violation.get("count", 1))
    except (TypeError, ValueError):
        amount = 1
    return name, amount


def _report_violations(files: Json | None) -> list[str]:
    file_items = files.get("files", []) if isinstance(files, dict) else []
    violations: Counter[str] = Counter()
    pairs = (
        _violation_name_and_count(violation)
        for item in file_items
        for violation in _valid_violations(item)
    )
    for name, amount in pairs:
        violations[name] += amount
    if not violations:
        return []
    return [
        "",
        "## Code Health rule violations",
        "",
        "| Rule | Count |",
        "|---|---:|",
        *[f"| {markdown_text(name)} | {count} |" for name, count in violations.most_common(30)],
    ]


def _component_row(component: dict[str, Any]) -> str:
    return (
        f"| {markdown_text(component.get('name'))} "
        f"| {markdown_text(component.get('status'))} "
        f"| {markdown_value(component.get('file_count'))} |"
    )


def _report_components(component_index: list[dict[str, Any]]) -> list[str]:
    if not component_index:
        return []
    return [
        "",
        "## Architectural components",
        "",
        "| Component | Status | Files |",
        "|---|---|---:|",
        *[_component_row(component) for component in component_index],
    ]


def _unavailable_row(item: dict[str, Any]) -> str:
    status = item.get("http_status") or item.get("error_type") or "error"
    return f"- `{markdown_text(item.get('endpoint'))}` — {markdown_text(status)}"


def _report_unavailable(unavailable: list[dict[str, Any]]) -> list[str]:
    if not unavailable:
        return []
    return [
        "",
        "## Unavailable endpoints",
        "",
        *[_unavailable_row(item) for item in unavailable],
    ]


def _report_footer() -> list[str]:
    return [
        "",
        "## Full data",
        "",
        "Start with `analysis.json`, `files.json`, `components.json`, and the other JSON files.",
        "`export-manifest.json` lists every artifact file, its SHA-256 hash, record counts,",
        "and any endpoint that could not be exported. No access token is written to this artifact.",
        "",
    ]


def build_markdown_report(
    data: ReportData | None = None,
    **legacy_data: Any,
) -> str:
    """Build a concise index, accepting both report input contracts."""

    if data is None:
        # ReportData deliberately retains the original keyword field names.
        data = ReportData(**legacy_data)
    elif legacy_data:
        raise TypeError("Pass either data or report fields, not both")

    analysis = data.analysis if isinstance(data.analysis, dict) else {}
    pagination = data.pagination or {}
    incomplete_pagination = [
        item
        for item in pagination.values()
        if not item.get("complete", False)
        or item.get("exported_page_count") != item.get("max_pages")
    ]
    sections = (
        _report_header(analysis, data.scope_preflight, data.unavailable, incomplete_pagination),
        _report_metrics(analysis),
        _report_counts(data.counts, analysis.get("summary") or {}),
        _report_pagination(pagination),
        _report_revisions(analysis),
        _report_file_summary(analysis),
        _report_file_health(data.files),
        _report_violations(data.files),
        _report_components(data.component_index),
        _report_unavailable(data.unavailable),
        _report_footer(),
    )
    report = "\n".join(line for section in sections for line in section)
    return redact_url_userinfo(report)


def numeric(value: Json) -> float | None:
    if isinstance(value, bool) or value is None:
        return None
    try:
        return float(value)
    except (TypeError, ValueError):
        return None


def markdown_text(value: Json) -> str:
    if value is None:
        return "—"
    return str(value).replace("|", "\\|").replace("\r", " ").replace("\n", " ")


def markdown_value(value: Json) -> str:
    if value is None:
        return "—"
    if value == "-":
        return "—"
    if value == "":
        return "—"
    return markdown_text(value)
