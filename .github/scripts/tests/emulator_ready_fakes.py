"""Injectable adb/clock fakes shared by emulator readiness tests."""

from __future__ import annotations

from typing import Callable

from emulator_common import CommandResult


HOME_XML = '<hierarchy><node text="Home" content-desc="" /></hierarchy>'
ANR_XML = '<hierarchy><node text="System UI isn\'t responding" content-desc="" /></hierarchy>'
LAUNCHER_WINDOW = (
    "  mCurrentFocus=Window{1 u0 com.android.launcher3/.uioverrides.QuickstepLauncher}\n"
    "  mFocusedApp=ActivityRecord{2 u0 com.android.launcher3/.uioverrides.QuickstepLauncher t7}\n"
)
OTHER_WINDOW = (
    "  mCurrentFocus=Window{1 u0 com.android.systemui/.statusbar.StatusBarWindow}\n"
    "  mFocusedApp=ActivityRecord{2 u0 com.android.systemui/.statusbar.StatusBar t7}\n"
)


class FakeClock:
    def __init__(self) -> None:
        self.now = 0.0

    def __call__(self) -> float:
        return self.now

    def sleep(self, seconds: float) -> None:
        self.now += seconds


class FakeAdb:
    def __init__(self, handler: Callable[[tuple[str, ...]], CommandResult]) -> None:
        self.handler = handler
        self.calls: list[tuple[tuple[str, ...], float]] = []

    def run(self, *args: str, timeout: float = 20) -> CommandResult:
        self.calls.append((args, timeout))
        return self.handler(args)


def ok(stdout: str = "") -> CommandResult:
    return CommandResult(0, stdout)


def _next(values, last):
    try:
        return next(values)
    except StopIteration:
        return last


def _sequence(options: dict, key: str):
    values = options[key]
    return iter(values), values[-1]


class FakeDevice:
    """Command dispatcher with independent handlers for each device subsystem."""

    def __init__(self, **options) -> None:
        defaults = {
            "loads": ("1 1 1 1/100 1",),
            "events": "",
            "ui_xml": HOME_XML,
            "keyguard_states": [False],
            "keyguard_output": None,
            "window_outputs": [LAUNCHER_WINDOW],
            "broadcast_result": None,
            "ui_result": None,
        }
        unknown = set(options).difference(defaults)
        if unknown:
            raise TypeError(f"Unknown fake device options: {sorted(unknown)}")
        self.options = defaults | options
        for key in ("loads", "keyguard_states", "window_outputs"):
            if not self.options[key]:
                self.options[key] = defaults[key]
        self.load_values, self.last_load = _sequence(self.options, "loads")
        self.keyguards, self.last_keyguard = _sequence(self.options, "keyguard_states")
        self.windows, self.last_window = _sequence(self.options, "window_outputs")
        self.exact_handlers, self.prefix_handlers = self._handlers()

    def _handlers(self):
        exact = {
            ("shell", "date", "+%s"): lambda: ok("1000\n"),
            ("shell", "getprop", "sys.boot_completed"): lambda: ok("1\n"),
            ("shell", "wm", "dismiss-keyguard"): ok,
            ("shell", "am", "wait-for-broadcast-idle"): self._broadcast,
            ("shell", "cat", "/proc/loadavg"): self._load,
            ("shell", "uiautomator", "dump", "/sdcard/emulator-ready.xml"): self._ui_dump,
            ("shell", "cat", "/sdcard/emulator-ready.xml"): self._ui_xml,
        }
        prefixes = (
            (("shell", "dumpsys", "window", "policy"), self._keyguard),
            (("shell", "dumpsys", "window"), self._window),
            (("shell", "sh", "-c"), lambda: ok("2\n")),
            (("logcat",), self._events),
        )
        return exact, prefixes

    def run(self, args: tuple[str, ...]) -> CommandResult:
        handler = self.exact_handlers.get(args)
        if handler is not None:
            return handler()
        for prefix, handler in self.prefix_handlers:
            if args[: len(prefix)] == prefix:
                return handler()
        # Optional diagnostics succeed with empty output unless a test overrides
        # the specific command that must trigger the failure.
        return ok()

    def _broadcast(self) -> CommandResult:
        return self.options["broadcast_result"] or ok()

    def _keyguard(self) -> CommandResult:
        if self.options["keyguard_output"] is not None:
            return ok(self.options["keyguard_output"])
        state = _next(self.keyguards, self.last_keyguard)
        value = "true" if state else "false"
        return ok(f"mShowingLockscreen={value}\nmDreamingLockscreen=false\n")

    def _window(self) -> CommandResult:
        return ok(_next(self.windows, self.last_window))

    def _load(self) -> CommandResult:
        return ok(_next(self.load_values, self.last_load) + "\n")

    def _events(self) -> CommandResult:
        return ok(self.options["events"])

    def _ui_dump(self) -> CommandResult:
        return self.options["ui_result"] or ok()

    def _ui_xml(self) -> CommandResult:
        return ok(self.options["ui_xml"])


def make_handler(**options) -> Callable[[tuple[str, ...]], CommandResult]:
    """Preserve the original keyword-based test helper with a smaller dispatcher."""
    return FakeDevice(**options).run
