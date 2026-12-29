"""Bounded, artifact-producing CodeScene analysis exporter."""

from __future__ import annotations

from dataclasses import dataclass, field
import hashlib
from pathlib import Path
import re
from typing import Any
import urllib.parse

from codescene_client import CodeSceneClient
from codescene_common import (
    ApiError,
    CodeSceneError,
    Json,
    analysis_id_of,
    redact_json_urls,
    utc_now,
    write_json,
)
from codescene_report import ReportData, build_markdown_report

@dataclass(frozen=True)
class PagedExportSpec:
    """The endpoint and output contract for one paginated export."""

    endpoint: str
    key: str
    relative_output: str
    query: dict[str, Any] | None = None
    required: bool = False


def _coerce_paged_export_spec(
    spec: PagedExportSpec | str | None,
    legacy_args: tuple[Any, ...],
    legacy_kwargs: dict[str, Any],
) -> PagedExportSpec:
    """Keep the original positional/keyword export call valid alongside specs."""

    if isinstance(spec, PagedExportSpec):
        return _spec_without_legacy_fields(spec, legacy_args, legacy_kwargs)
    return _legacy_paged_export_spec(spec, legacy_args, legacy_kwargs)


def _spec_without_legacy_fields(
    spec: PagedExportSpec,
    legacy_args: tuple[Any, ...],
    legacy_kwargs: dict[str, Any],
) -> PagedExportSpec:
    if legacy_args or legacy_kwargs:
        raise TypeError("Pass either a PagedExportSpec or its individual fields")
    return spec


def _legacy_paged_export_spec(
    spec: str | None,
    legacy_args: tuple[Any, ...],
    legacy_kwargs: dict[str, Any],
) -> PagedExportSpec:
    endpoint = _legacy_export_endpoint(spec, legacy_kwargs)
    if len(legacy_args) > 2:
        raise TypeError("query and required must be keywords in the legacy call")
    return PagedExportSpec(endpoint, *legacy_args, **legacy_kwargs)


def _legacy_export_endpoint(
    spec: str | None,
    legacy_kwargs: dict[str, Any],
) -> str:
    if spec is None:
        spec = legacy_kwargs.pop("endpoint", None)
    if not isinstance(spec, str):
        raise TypeError("export_paged requires a PagedExportSpec or an endpoint")
    return spec


@dataclass(eq=False, repr=False)
class _PagedExportState:
    """Mutable state for one bounded paginated export."""

    client: CodeSceneClient
    endpoint: str
    key: str
    query: dict[str, Any] | None
    pagination: dict[str, Any]
    items: list[Json] = field(default_factory=list, init=False)
    first_page: dict[str, Any] = field(default_factory=dict, init=False)
    page: int = field(default=1, init=False)
    max_pages: int = field(default=1, init=False)

    def collect(self) -> None:
        while True:
            data = self._request_page()
            self._accept_page(data)
            if self.page >= self.max_pages:
                break
            self._require_nonempty_page(data)
            self._advance_page()

    def _request_page(self) -> dict[str, Any]:
        # Copy the original query for every request; in particular,
        # refactoring_targets=true must also be sent on page 2+.
        page_query = dict(self.query or {})
        page_query["page"] = self.page
        response = self.client.request("GET", self.endpoint, query=page_query)
        data = response.data
        if not isinstance(data, dict) or not isinstance(data.get(self.key), list):
            raise CodeSceneError(
                f"{self.endpoint} page {self.page} did not return an object containing a '{self.key}' array"
            )
        return data

    def _accept_page(self, data: dict[str, Any]) -> None:
        self._validate_page_number(data)
        if self.page == 1:
            self.first_page = data
        self.items.extend(data[self.key])
        self.pagination["record_count"] = len(self.items)
        self._update_max_pages(data)
        self.pagination.update(
            {
                "exported_page_count": self.page,
                "max_pages": self.max_pages,
            }
        )
        print(f"Exported {self.endpoint} page {self.page}/{self.max_pages}", flush=True)

    def _validate_page_number(self, data: dict[str, Any]) -> None:
        if data.get("page") is None:
            return
        try:
            returned_page = int(data["page"])
        except (TypeError, ValueError) as error:
            raise CodeSceneError(
                f"{self.endpoint} page {self.page} returned an invalid page value"
            ) from error
        if returned_page != self.page:
            raise CodeSceneError(
                f"{self.endpoint} returned page {returned_page} when page {self.page} was requested"
            )

    def _update_max_pages(self, data: dict[str, Any]) -> None:
        try:
            # Retain the largest advertised page count. A later page
            # must not be able to shorten an already-known export.
            reported_max_pages = max(1, int(data.get("max_pages", self.max_pages)))
            self.max_pages = max(self.max_pages, reported_max_pages)
        except (TypeError, ValueError) as error:
            raise CodeSceneError(
                f"{self.endpoint} page {self.page} returned an invalid max_pages value"
            ) from error

    def _require_nonempty_page(self, data: dict[str, Any]) -> None:
        if not data[self.key]:
            raise CodeSceneError(
                f"{self.endpoint} returned an empty page {self.page} before max_pages={self.max_pages}"
            )

    def _advance_page(self) -> None:
        self.page += 1
        if self.page > 10000:
            raise CodeSceneError(f"{self.endpoint} exceeded the 10000-page safety limit")


@dataclass(eq=False, repr=False)
class AnalysisExporter:
    """Export all available data for one completed analysis."""

    client: CodeSceneClient
    output_dir: Path
    analysis_id: str = field(kw_only=True)
    previous_analysis_id: str | None = field(kw_only=True)
    triggered: bool = field(kw_only=True)
    project: Json = field(kw_only=True)
    started_at: str = field(kw_only=True)
    scope_preflight: Json = field(default=None, kw_only=True)
    analysis_path: str = field(init=False)
    unavailable: list[dict[str, Any]] = field(default_factory=list, init=False)
    counts: dict[str, int] = field(default_factory=dict, init=False)
    component_index: list[dict[str, Any]] = field(default_factory=list, init=False)
    # Keyed by output path so endpoints sharing a result key (notably
    # technical-debt) cannot overwrite each other's counts or page state.
    pagination: dict[str, dict[str, Any]] = field(default_factory=dict, init=False)

    def __post_init__(self) -> None:
        self.analysis_path = f"{self.client.project_path}/analyses/{self.analysis_id}"

    @property
    def incomplete_paginated_exports(self) -> list[dict[str, Any]]:
        return [
            item
            for item in self.pagination.values()
            if not item.get("complete", False)
            or item.get("exported_page_count") != item.get("max_pages")
        ]

    @property
    def api_export_complete(self) -> bool:
        return not self.unavailable and not self.incomplete_paginated_exports

    def _record_unavailable(self, endpoint: str, error: CodeSceneError) -> None:
        item: dict[str, Any] = {"endpoint": endpoint}
        if isinstance(error, ApiError):
            item["http_status"] = error.status
        else:
            item["error_type"] = type(error).__name__
        self.unavailable.append(item)
        print(f"::warning::Export unavailable for {endpoint}: {error}", flush=True)

    def export_optional(self, endpoint: str, relative_output: str) -> Json | None:
        try:
            response = self.client.request("GET", endpoint)
        except CodeSceneError as error:
            self._record_unavailable(endpoint, error)
            return None
        data = redact_json_urls(response.data)
        write_json(self.output_dir / relative_output, data)
        if isinstance(data, list):
            count_key = Path(relative_output).with_suffix("").as_posix()
            self.counts[count_key] = len(data)
        return data

    def export_paged(
        self,
        spec: PagedExportSpec | str | None = None,
        *legacy_args: Any,
        **legacy_kwargs: Any,
    ) -> Json | None:
        spec = _coerce_paged_export_spec(spec, legacy_args, legacy_kwargs)
        endpoint = spec.endpoint
        key = spec.key
        relative_output = spec.relative_output
        query = spec.query
        output_path = Path(relative_output).as_posix()
        pagination: dict[str, Any] = {
            "endpoint": endpoint,
            "output": output_path,
            "result_key": key,
            "exported_page_count": 0,
            "max_pages": None,
            "record_count": 0,
            "complete": False,
        }
        self.pagination[output_path] = pagination
        state = _PagedExportState(self.client, endpoint, key, query, pagination)
        try:
            state.collect()
        except CodeSceneError as error:
            # Keep the partial page state even when no partial JSON file is
            # written. The manifest must never describe this as complete.
            pagination["complete"] = False
            if spec.required:
                raise
            error_endpoint = endpoint
            if query:
                error_endpoint += "?" + urllib.parse.urlencode(query)
            self._record_unavailable(error_endpoint, error)
            return None
        return self._write_paged_export(state, relative_output, output_path)

    def _write_paged_export(
        self,
        state: _PagedExportState,
        relative_output: str,
        output_path: str,
    ) -> Json:
        combined = {
            key_name: value
            for key_name, value in state.first_page.items()
            if key_name not in {"page", "max_pages", state.key}
        }
        combined.update(
            {
                "page": 1,
                "max_pages": state.max_pages,
                "exported_page_count": state.page,
                state.key: state.items,
            }
        )
        write_json(self.output_dir / relative_output, combined)
        # Use the output path rather than the API result key. Both technical-
        # debt endpoints return `result`, but need independent count entries;
        # retaining nested directories also keeps component outputs distinct.
        count_key = Path(relative_output).with_suffix("").as_posix()
        self.counts[count_key] = len(state.items)
        # Normally the loop ends at page == max_pages. Keep the equality
        # check explicit so inconsistent API metadata cannot be called complete.
        state.pagination["complete"] = state.page == state.max_pages
        return combined

    def run(self) -> tuple[Json, Json | None]:
        analysis = self._read_analysis()
        files = self.export_paged(
            PagedExportSpec(
                self.analysis_path + "/files",
                "files",
                "files.json",
                query={"page_size": 200, "order_by": "change_frequency"},
                required=True,
            )
        )
        components = self._export_core_collections()
        self._export_optional_endpoints()
        self._export_component_details(components)
        self._write_project_status()
        return analysis, files

    def _read_analysis(self) -> Json:
        analysis_response = self.client.request("GET", self.analysis_path)
        analysis = analysis_response.data
        if analysis_id_of(analysis) != self.analysis_id:
            raise CodeSceneError("CodeScene returned a different analysis ID than requested")
        write_json(self.output_dir / "analysis.json", analysis)
        return analysis

    def _export_core_collections(self) -> Json | None:
        components = self.export_paged(
            PagedExportSpec(
                self.analysis_path + "/components",
                "components",
                "components.json",
            )
        )
        self.export_paged(
            PagedExportSpec(
                self.analysis_path + "/commits",
                "commits",
                "commits.json",
                query={"page_size": 200},
            )
        )
        self.export_paged(
            PagedExportSpec(
                self.analysis_path + "/issues",
                "issues",
                "issues.json",
                query={"page_size": 200},
            )
        )
        return components

    def _export_optional_endpoints(self) -> None:
        # The fourth tuple item is the paginated result key. Technical-debt
        # uses `result` for both variants; treating it as a one-off optional
        # endpoint silently saved only page 1.
        optional_endpoints = [
            (self.analysis_path + "/commit-activity", "commit-activity.json", None, None),
            (self.analysis_path + "/author-statistics", "author-statistics.json", None, None),
            (self.analysis_path + "/branch-statistics", "branch-statistics.json", None, None),
            (self.analysis_path + "/technical-debt", "technical-debt.json", None, "result"),
            (
                self.analysis_path + "/technical-debt",
                "technical-debt-refactoring-targets.json",
                {"refactoring_targets": "true"},
                "result",
            ),
            (self.analysis_path + "/experience/languages", "experience-languages.json", None, None),
            (self.client.project_path + "/repositories", "repositories.json", None, None),
            ("/metadata/code-health-rules", "code-health-rules.json", None, None),
            ("/version", "version.json", None, None),
        ]
        for endpoint, output, query, result_key in optional_endpoints:
            self._export_optional_endpoint(endpoint, output, query, result_key)

    def _export_optional_endpoint(
        self,
        endpoint: str,
        output: str,
        query: dict[str, Any] | None,
        result_key: str | None,
    ) -> None:
        if result_key is not None:
            self.export_paged(PagedExportSpec(endpoint, result_key, output, query=query))
        elif query:
            try:
                response = self.client.request("GET", endpoint, query=query)
                write_json(self.output_dir / output, response.data)
            except CodeSceneError as error:
                self._record_unavailable(endpoint + "?" + urllib.parse.urlencode(query), error)
        else:
            self.export_optional(endpoint, output)

    def _export_component_details(self, components: Json | None) -> None:
        if components:
            self._export_components(components.get("components", []))

    def _write_project_status(self) -> None:
        safe_project = {
            key: self.project.get(key)
            for key in ("id", "name", "analysis_status", "analysis_errors")
            if key in self.project
        }
        write_json(self.output_dir / "project-status.json", safe_project)

    def _export_components(self, components: list[Json]) -> None:
        for index, component in enumerate(components, start=1):
            self._export_component(index, component)
        write_json(self.output_dir / "component-details-index.json", self.component_index)

    def _export_component(self, index: int, component: Json) -> None:
        if not isinstance(component, dict):
            self._record_unavailable(
                f"{self.analysis_path}/components[{index}]",
                CodeSceneError("Component entry is not an object"),
            )
            return
        name, ref, candidates = self._component_identity(index, component)
        details_endpoint, details, last_error = self._find_component_details(candidates)
        entry, prefix = self._component_entry(index, name, ref)
        if details_endpoint is None or details is None:
            entry["status"] = "unavailable"
            self.component_index.append(entry)
            self._record_unavailable(
                f"{self.analysis_path}/components/{name}",
                last_error or CodeSceneError("Component details unavailable"),
            )
            return
        self._export_available_component(entry, prefix, details_endpoint, details)

    def _component_identity(self, index: int, component: dict[str, Any]) -> tuple[str, str, list[str]]:
        name = str(component.get("name") or f"component-{index}")
        ref = str(component.get("ref") or "")
        candidates = [name]
        ref_name = urllib.parse.unquote(ref.rstrip("/").rsplit("/", 1)[-1])
        if ref_name and ref_name not in candidates:
            candidates.append(ref_name)
        return name, ref, candidates

    def _find_component_details(
        self,
        candidates: list[str],
    ) -> tuple[str | None, Json | None, CodeSceneError | None]:
        details_endpoint = None
        details = None
        last_error: CodeSceneError | None = None
        for candidate in candidates:
            endpoint = (
                f"{self.analysis_path}/components/"
                + urllib.parse.quote(candidate, safe="")
            )
            try:
                details = self.client.request("GET", endpoint).data
                details_endpoint = endpoint
                break
            except ApiError as error:
                last_error = error
                if error.status != 404:
                    break
            except CodeSceneError as error:
                last_error = error
                break
        return details_endpoint, details, last_error

    def _component_entry(self, index: int, name: str, ref: str) -> tuple[dict[str, Any], str]:
        slug = re.sub(r"[^A-Za-z0-9._-]+", "-", name).strip(".-")[:60]
        slug = slug or "component"
        prefix = f"{index:04d}-{slug}"
        return {"name": name, "ref": ref}, prefix

    def _export_available_component(
        self,
        entry: dict[str, Any],
        prefix: str,
        details_endpoint: str,
        details: Json,
    ) -> None:
        details_output = f"components/details/{prefix}.json"
        write_json(self.output_dir / details_output, details)
        entry["details_file"] = details_output
        files_output = f"components/files/{prefix}.json"
        component_files = self.export_paged(
            PagedExportSpec(
                details_endpoint + "/files",
                "files",
                files_output,
                query={"page_size": 200, "order_by": "change_frequency"},
            )
        )
        if component_files is not None:
            entry["files_file"] = files_output
            entry["file_count"] = len(component_files.get("files", []))
        experience_output = f"components/experience/{prefix}.json"
        experience = self.export_optional(
            details_endpoint + "/experience/languages",
            experience_output,
        )
        if experience is not None:
            entry["experience_file"] = experience_output
        entry["status"] = "exported"
        self.component_index.append(entry)

    def write_report(self, analysis: Json, files: Json | None) -> None:
        report = build_markdown_report(
            ReportData(
                analysis=analysis,
                files=files,
                counts=self.counts,
                unavailable=self.unavailable,
                component_index=self.component_index,
                scope_preflight=self.scope_preflight,
                pagination=self.pagination,
            )
        )
        (self.output_dir / "report.md").write_text(report, encoding="utf-8")

    def write_manifest(self) -> None:
        files: list[dict[str, Any]] = []
        incomplete_exports = self.incomplete_paginated_exports
        for path in sorted(self.output_dir.rglob("*")):
            if not path.is_file() or path.name == "export-manifest.json":
                continue
            content = path.read_bytes()
            files.append(
                {
                    "path": path.relative_to(self.output_dir).as_posix(),
                    "bytes": len(content),
                    "sha256": hashlib.sha256(content).hexdigest(),
                }
            )
        write_json(
            self.output_dir / "export-manifest.json",
            {
                "schema_version": 1,
                "project_id": self.client.project_id,
                "analysis_id": self.analysis_id,
                "previous_analysis_id": self.previous_analysis_id,
                "triggered_new_analysis": self.triggered,
                "analysis_status": self.project.get("analysis_status"),
                "full_code_health_scope": self.scope_preflight,
                "started_at": self.started_at,
                "completed_at": utc_now(),
                "api_export_complete": self.api_export_complete,
                "pagination_complete": not incomplete_exports,
                "unavailable_endpoints": self.unavailable,
                "pagination": self.pagination,
                "incomplete_exports": incomplete_exports,
                "counts": self.counts,
                "notes": [
                    "All pages of successful paginated endpoints are combined without dropping item fields.",
                    "pagination records output-specific page counts, record counts, and completion state.",
                    "Project configuration and PM integration credentials are intentionally not exported.",
                    "api_export_complete is false for unavailable endpoints or incomplete paginated exports.",
                    "Artifacts can contain author names, issue data, repository paths, and internal analysis paths.",
                ],
                "files": files,
            },
        )


def write_artifact_readme(output_dir: Path) -> None:
    (output_dir / "README.txt").write_text(
        "CodeScene full-scan artifact\n"
        "===========================\n\n"
        "1. Read report.md for the summary and direct links to the main datasets.\n"
        "2. Read export-manifest.json to verify endpoint coverage, counts, and SHA-256 hashes.\n"
        "3. Use the JSON files for the complete data returned by each successful endpoint.\n"
        "4. polling-status.json and project-status.json describe the completed analysis state.\n\n"
        "If api_export_complete is false, unavailable_endpoints and incomplete_exports list what is missing.\n"
        "pagination records each output's exported pages, maximum pages, records, and completion state.\n"
        "Project configuration and PM integration credentials are not exported.\n"
        "The access token is not exported. Treat the artifact as sensitive: it can contain\n"
        "author names, issue data, repository paths, and internal CodeScene analysis paths.\n",
        encoding="utf-8",
    )
