#!/usr/bin/env python3
"""Drives both apps on a running emulator through their whole story, the way two people would.

Sign up, pair, share the position, press SOS with and without a connection, be alerted on a silent
phone, and remove the child. The server is e2e/server.py, and what reached it is checked in its
database.

Needs the "e2e" builds of both apps and a PostgreSQL server on which the current user may create
databases. Run: python3 e2e/run.py
"""
import contextlib
import re
import subprocess
import sys
import threading
import time
from pathlib import Path
from xml.etree import ElementTree

ROOT = Path(__file__).resolve().parent.parent
BUILD = ROOT / "e2e" / "build"
CHILD, PARENT = "com.famliy.child", "com.famliy.parent"
DATABASE, PORT = "famliy_e2e", "8443"
LATITUDE, LONGITUDE = "33.3152", "44.3661"
CALLER = "5550100"
DUMP = "/data/local/tmp/e2e.xml"

# Set while the apps are meant to reach the server. They do so through the cable (adb reverse).
online = threading.Event()

report = []  # (passed, title, detail)
screens = []  # (title, what was on screen)


class Failure(Exception):
    pass


def run(*command, check=True, timeout=120, **options):
    for _ in range(5):
        result = subprocess.run(
            command, capture_output=True, encoding="utf-8", errors="replace", timeout=timeout, **options
        )
        # The emulator sometimes drops its connection for a moment. The command has not run then.
        if not re.search(r"^(adb|error): (device offline|no devices|device .* not found)", result.stderr, re.MULTILINE):
            break
        time.sleep(3)
    if check and result.returncode:
        raise Failure(f"{' '.join(command)}\n{(result.stdout + result.stderr)[-1500:]}")
    return result.stdout


def shell(command, check=True):
    return run("adb", "shell", command, check=check)


# ---------------------------------------------------------------- reading and touching the screen


class Screen:
    def __init__(self, xml):
        self.root = ElementTree.fromstring(xml)
        self.parent = {child: node for node in self.root.iter() for child in node}

    def find(self, wanted):
        """The first node with this exact text, or matching this compiled pattern."""
        for node in self.root.iter("node"):
            text = node.get("text") or ""
            if wanted.search(text) if isinstance(wanted, re.Pattern) else text == wanted:
                return node
        return None

    def switch(self):
        return next((node for node in self.root.iter("node") if node.get("checkable") == "true"), None)

    def button(self, node):
        """The part of the screen that reacts to a touch on this node."""
        while node is not None and node.get("clickable") != "true":
            node = self.parent.get(node)
        return node

    def texts(self):
        return [node.get("text") for node in self.root.iter("node") if node.get("text")]

    def describe(self):
        return "\n".join(
            f"{node.get('bounds'):<24}{'' if node.get('enabled') == 'true' else '(off) '}{node.get('text')}"
            for node in self.root.iter("node")
            if node.get("text")
        )


def screen():
    for _ in range(10):
        shell(f"rm -f {DUMP}; uiautomator dump {DUMP}", check=False)
        xml = run("adb", "exec-out", "cat", DUMP, check=False)
        with contextlib.suppress(ValueError, ElementTree.ParseError):
            current = Screen(xml[xml.index("<"):])
            error = current.find(re.compile("isn.t responding|keeps stopping"))
            if error is None:
                return current
            if "Famliy" in error.get("text"):
                raise Failure(error.get("text"))
            # The emulator's own screens stop responding when it is busy. The app lies below this notice.
            buttons = [current.find(label) for label in ("Wait", "Close app")]
            touch(next(button for button in buttons if button is not None))
        time.sleep(1)
    raise Failure("Android did not describe its screen")


def center(node):
    left, top, right, bottom = map(int, re.findall(r"-?\d+", node.get("bounds")))
    return (left + right) // 2, (top + bottom) // 2


def touch(node):
    x, y = center(node)
    shell(f"input tap {x} {y}")


def swipe(down):
    # Stays above the keyboard, where a swipe would type.
    start, end = (1300, 450) if down else (450, 1300)
    shell(f"input swipe 540 {start} 540 {end} 500")
    time.sleep(0.8)


def wait_for(wanted, seconds=60, scroll=True):
    """Waits until the text is on screen, scrolling to one end and then the other to look for it."""
    deadline = time.monotonic() + seconds
    down, previous = True, None
    while True:
        current = screen()
        node = current.find(wanted)
        if node is not None:
            return current, node
        if time.monotonic() > deadline:
            text = wanted.pattern if isinstance(wanted, re.Pattern) else wanted
            raise Failure(f"«{text}» did not appear. On screen: {current.texts()}")
        if scroll:
            if current.texts() == previous:
                down = not down
            previous = current.texts()
            swipe(down)
        else:
            time.sleep(0.7)


def wait_gone(wanted, seconds=30):
    deadline = time.monotonic() + seconds
    while screen().find(wanted) is not None:
        if time.monotonic() > deadline:
            raise Failure(f"«{wanted}» did not go away")
        time.sleep(0.7)


def tap(wanted, seconds=60, scroll=True):
    deadline = time.monotonic() + seconds
    while True:
        current, node = wait_for(wanted, max(1.0, deadline - time.monotonic()), scroll)
        button = current.button(node)
        if button is not None and button.get("enabled") == "true":
            return touch(button)
        if time.monotonic() > deadline:
            raise Failure(f"«{wanted}» is on screen but cannot be pressed")
        time.sleep(0.5)


def keyboard_open():
    return "mInputShown=true" in shell("dumpsys input_method", check=False)


def close_keyboard():
    """The way a person does it. On a small phone it covers half of the screen."""
    if keyboard_open():
        shell("input keyevent 4")
        time.sleep(1)


def type_into(label, value, close=True):
    tap(label)
    time.sleep(1.5)
    shell(f"input text '{value}'")
    time.sleep(1)
    typed = [node.get("text") for node in screen().root.iter("node") if node.get("class") == "android.widget.EditText"]
    # A password is shown as dots, so only its length can be compared.
    if not any(text == value or (text and len(text) == len(value) and set(text) == {"•"}) for text in typed):
        raise Failure(f"typed {value!r} into «{label}», but the fields show {typed}")
    if close:
        close_keyboard()


def open_app(package):
    for _ in range(4):
        shell(f"am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n {package}/.MainActivity")
        time.sleep(1.5)
        if front_app() == package:
            return
        shell("input keyevent 4")  # A page of Android's settings was left open on top of the app.
        time.sleep(1)
    raise Failure(f"{package} does not come to the front; {front_app()} is there")


def front_app():
    found = re.search(r"topResumedActivity=\S+ \S+ ([\w.]+)/", shell("dumpsys activity activities", check=False))
    return found[1] if found else "unknown"


def notifications(package):
    """Titles of this app's notifications in the shade."""
    dump = shell("dumpsys notification --noredact", check=False)
    records = re.split(r"\n\s+NotificationRecord\(", dump.split("mArchive")[0])[1:]
    return [
        title[1]
        for record in records
        if f"pkg={package}" in record.split("\n")[0]
        for title in [re.search(r"android\.title=String \((.*)\)", record)]
        if title
    ]


def silence_phone():
    # The second command is for versions of Android that do not know the first.
    shell("cmd audio set-ringer-mode SILENT; cmd media_session volume --stream 2 --set 0", check=False)
    mode = re.search(r"mode \(internal\) = (\w+)", shell("dumpsys audio", check=False))
    if mode is None or mode[1] == "NORMAL":
        raise Failure(f"the phone did not become silent: {mode and mode[0]}")
    return mode[1]


def sounds():
    """The sounds that Android is playing. It lists them even where there is no loudspeaker."""
    return re.findall(r"AudioPlaybackConfiguration[^\n]*state:started[^\n]*", shell("dumpsys audio", check=False))


def alarm_sounds():
    return any("USAGE_ALARM" in sound for sound in sounds())


def wait_alarm():
    try:
        wait_until(alarm_sounds, 40, "no alarm")
    except Failure as error:
        dump = shell("dumpsys notification", check=False).splitlines()
        muted = [line.strip() for line in dump if "disable_effects" in line][-5:]
        raise Failure(f"{error}. Android's reasons to keep alerts quiet: {muted}") from None


def call_state():
    """0 without a call, 1 while the phone rings, 2 during a call."""
    return max(re.findall(r"mCallState=(\d)", shell("dumpsys telephony.registry", check=False)), default="unknown")


def answered():
    """Presses the button of a headset, which answers a call, and tells whether it did."""
    if call_state() == "1":
        shell("input keyevent 79")
        time.sleep(1)
    return call_state() == "2"


def wait_until(condition, seconds, problem):
    deadline = time.monotonic() + seconds
    while not condition():
        if time.monotonic() > deadline:
            raise Failure(f"{problem}. Playing: {sounds()}. Calls: {call_state()}. In front: {front_app()}")
        time.sleep(0.5)


def background_check():
    """Makes the parent's periodic check due by moving the phone's clock, and lets Android run it."""
    shell(f"settings put global auto_time 0; su 0 date @{int(shell('date +%s')) + 16 * 60}")
    listed = shell(f"dumpsys jobscheduler {PARENT}", check=False)
    jobs = sorted(set(re.findall(rf"JOB \S*/(\d+): [^\n]*{re.escape(PARENT)}/androidx", listed)))
    if not jobs:
        raise Failure(f"no check is scheduled: {listed[-1500:]}")
    return "; ".join(
        f"job {job}: " + shell(f"cmd jobscheduler run -f -n androidx.work.systemjobscheduler {PARENT} {job} 2>&1", check=False).strip()
        for job in jobs
    )


# ---------------------------------------------------------------- what reached the server


def query(sql):
    return run("psql", "-qAtX", "-d", DATABASE, "-c", sql).strip()


def wait_query(sql, expected, seconds, what):
    """Waits until the query answers [expected]; returns how long that took."""
    started = time.monotonic()
    while True:
        value = query(sql)
        if value == expected:
            return time.monotonic() - started
        if time.monotonic() - started > seconds:
            raise Failure(f"{what}: the server has {value!r} instead of {expected!r} after {seconds} s")
        time.sleep(0.5)


# ---------------------------------------------------------------- reporting


def check_exempt(package):
    if package not in shell("dumpsys deviceidle whitelist"):
        raise Failure(f"{package} is not exempt from battery optimization")


def crash():
    log = run("adb", "logcat", "-b", "crash", "-d", check=False)
    return log if CHILD in log or PARENT in log else ""


@contextlib.contextmanager
def step(title, required=True):
    details = []
    try:
        yield details
        if crash():
            raise Failure("an app crashed:\n" + "\n".join(crash().splitlines()[:25]))
        report.append((True, title, "; ".join(details)))
    except (Failure, subprocess.TimeoutExpired) as error:
        report.append((False, title, "; ".join([*details, str(error)])))
        with contextlib.suppress(Failure, subprocess.TimeoutExpired):
            snapshot(f"When this failed: {title}")
        if required:
            raise


def snapshot(title):
    screens.append((title, screen().describe()))
    folder = ROOT / "screenshots"
    folder.mkdir(exist_ok=True)
    picture = subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True, timeout=60).stdout
    (folder / f"{len(screens):02}.png").write_bytes(picture)


def annotate(kind, title, text):
    """Shows the text on the run's page, which can be read without opening the log."""
    pieces = [""]
    for line in text.splitlines():
        # GitHub cuts a note after 4,096 bytes and shows at most ten of a kind.
        if len((pieces[-1] + line).encode()) > 3800:
            pieces.append("")
        pieces[-1] += line + "\n"
    for piece in pieces[:8]:
        escaped = piece.replace("%", "%25").replace("\r", "").replace("\n", "%0A")
        print(f"::{kind} title={title}::{escaped}", flush=True)


def diagnostics(server_log):
    """What usually explains a failure: the server's answers, the apps' logs and Android's view of the position."""
    wanted = re.compile(r"last location=|provider:|famliy", re.IGNORECASE)
    location = [line.strip() for line in shell("dumpsys location", check=False).splitlines() if wanted.search(line)]
    pids = shell(f"pidof {CHILD}; pidof {PARENT}", check=False).split()
    noise = re.compile(r"EGL_emulation|ImeTracker|InsetsController|InputMethodManager|FrameTracker")
    log = [
        line
        for pid in pids
        for line in run("adb", "logcat", "-d", "-v", "time", "-t", "500", f"--pid={pid}", check=False).splitlines()
        if not noise.search(line)
    ][-80:]
    system = run("adb", "logcat", "-d", "-v", "time", "-t", "3000", "ActivityManager:W", "ActivityTaskManager:W", "*:S", check=False)
    return "\n".join([
        "SERVER", *server_log.read_text(encoding="utf-8").splitlines()[-25:],
        "POSITION", *location[:40],
        "APPS", *log,
        "SYSTEM", *[line for line in system.splitlines() if "famliy" in line][-20:],
    ])


def publish(server_log):
    failed = [title for passed, title, _ in report if not passed]
    lines = [f"{'PASS' if passed else 'FAIL'}  {title}{'  -  ' + detail if detail else ''}" for passed, title, detail in report]
    print("\n".join(lines))
    annotate("error" if failed else "notice", "End-to-end test", "\n".join(lines))
    annotate("notice", "Screens", "\n\n".join(f"{title}\n{content}" for title, content in screens))
    if failed:
        annotate("warning", "Diagnostics", diagnostics(server_log)[:20000])
    return not failed


# ---------------------------------------------------------------- the story


def prepare():
    run("dropdb", "--if-exists", DATABASE)
    run("psql", "-q", "-d", "postgres", "-c", "drop role if exists anon, authenticated")
    run("createdb", DATABASE)
    files = [ROOT / "backend/tests/00_supabase_stub.sql", *sorted((ROOT / "backend/supabase/migrations").glob("*.sql"))]
    for file in files:
        run("psql", "-q", "-v", "ON_ERROR_STOP=1", "-d", DATABASE, "-f", str(file))

    # After its first start Android is busy with itself for a while.
    for _ in range(40):
        if float(shell("cat /proc/loadavg").split()[0]) < 4:
            break
        time.sleep(3)

    # About the size of a phone, instead of the emulator's tiny default. Android may cut the height.
    shell("wm size 1080x2340; wm density 420")
    shell("svc power stayon true; input keyevent 82")
    shell("settings put global hide_error_dialogs 1; settings put secure autofill_service null")
    shell("cmd location set-location-enabled true", check=False)
    for app in ("child", "parent"):
        run("adb", "uninstall", f"com.famliy.{app}", check=False)
        run("adb", "install", str(ROOT / f"apps/{app}/build/outputs/apk/e2e/{app}-e2e.apk"))
    run("adb", "logcat", "-c", check=False)
    run("adb", "logcat", "-b", "crash", "-c", check=False)

    if "OK" not in run("adb", "emu", "geo", "fix", LONGITUDE, LATITUDE):
        raise Failure("the emulator does not accept a position")

    def keep_alive():
        """Repeats the position, and the way to the server, which is lost whenever the connection drops."""
        while True:
            with contextlib.suppress(Failure, subprocess.TimeoutExpired):
                run("adb", "emu", "geo", "fix", LONGITUDE, LATITUDE, check=False)
                if online.is_set():
                    run("adb", "reverse", f"tcp:{PORT}", f"tcp:{PORT}", check=False)
            time.sleep(2)

    online.set()
    threading.Thread(target=keep_alive, daemon=True).start()
    time.sleep(5)


def story():
    with step("The server and the phone are ready"):
        prepare()

    with step("The parent creates an account"):
        open_app(PARENT)
        wait_for("لوحة ولي الأمر")
        snapshot("Parent: first screen")
        type_into("البريد الإلكتروني", "parent@example.com")
        type_into("كلمة المرور", "e2e-password")
        tap("إنشاء حساب جديد")
        wait_for(re.compile("لم تضف طفلاً بعد"))

    with step("The parent allows notifications"):
        tap("السماح بالإشعارات")
        tap("Allow", scroll=False)
        wait_gone("تنبيهات SOS متوقفة")

    with step("The parent allows background work"):
        tap("السماح بالعمل في الخلفية")
        tap("Allow", scroll=False)
        wait_gone("السماح بالعمل في الخلفية")
        check_exempt(PARENT)

    with step("The parent adds a child and gets a code") as details:
        tap("إضافة طفل")
        type_into("اسم الطفل", "Ahmed")
        type_into("رقم هاتفك أنت", "+9647700000000")
        snapshot("Parent: adding a child")
        tap("إضافة وإنشاء رمز")
        _, node = wait_for(re.compile(r"^[A-Z2-9]{4}-[A-Z2-9]{4}$"))
        code = node.get("text")
        snapshot("Parent: pairing code")
        details.append(f"code {code}")

    with step("A wrong code is refused with a clear message"):
        open_app(CHILD)
        wait_for("ربط هذا الهاتف بولي أمرك")
        snapshot("Child: first screen")
        type_into("رمز الاقتران", "WRNG-2222")
        tap("ربط الهاتف")
        wait_for(re.compile("الرمز غير صحيح"))

    with step("The child's phone is paired"):
        shell("pm clear " + CHILD)
        open_app(CHILD)
        type_into("رمز الاقتران", code.lower(), close=False)
        if screen().find("ربط الهاتف") is None:
            close_keyboard()
        tap("ربط الهاتف")
        wait_for("مرحباً Ahmed")
        wait_for("اتصل بولي الأمر")
        if keyboard_open():
            raise Failure("the keyboard stayed open after pairing")
        snapshot("Child: home screen after pairing")

    with step("The parent sees the paired phone"):
        open_app(PARENT)
        wait_for(re.compile("آخر اتصال"))
        wait_gone(code)
        snapshot("Parent: child details after pairing")

    with step("The child allows background work"):
        open_app(CHILD)
        tap("السماح بالعمل في الخلفية")
        tap("Allow", scroll=False)
        wait_gone("السماح بالعمل في الخلفية")
        check_exempt(CHILD)

    with step("The child allows the position for SOS only"):
        open_app(CHILD)
        tap("السماح بإرسال موقعي مع SOS")
        tap("While using the app", scroll=False)
        wait_gone(re.compile("إذن الموقع غير مفعّل"))
        time.sleep(3)
        if query("select count(*) from locations") != "0":
            raise Failure("a position was sent although sharing is off")

    with step("SOS reaches the server and opens the dialer") as details:
        tap("طلب مساعدة SOS")
        seconds = wait_query("select count(*) from sos_alerts", "1", 20, "SOS alert")
        details.append(f"alert after {seconds:.1f} s")
        details.append(f"then on screen: {front_app()}")

    # The permission covers only the time the app is in use, and the dialer has just covered it.
    with step("SOS carries the position although the dialer covers the app", required=False) as details:
        located = f"select count(*) from sos_alerts where round(latitude::numeric, 3) = round({LATITUDE}, 3)"
        details.append(f"after another {wait_query(located, '1', 60, 'position in the SOS alert'):.1f} s")

    with step("The parent sees where to go", required=False):
        open_app(PARENT)
        wait_for("Ahmed يطلب المساعدة")
        snapshot("Parent: SOS alert")
        wait_for("فتح موقعه على الخريطة")

    with step("The parent is alerted and answers"):
        open_app(PARENT)
        wait_for("Ahmed يطلب المساعدة")
        if "Ahmed يطلب المساعدة" not in notifications(PARENT):
            raise Failure(f"no notification; the shade has {notifications(PARENT)}")
        tap("شاهدت الطلب")
        wait_gone("Ahmed يطلب المساعدة")
        wait_query("select count(*) from sos_alerts where acknowledged_at is null", "0", 10, "answer")
        if notifications(PARENT):
            raise Failure("the notification stayed after the alert was answered")

    with step("The child sees that the alert was seen"):
        open_app(CHILD)
        wait_for(re.compile("شاهد ولي أمرك التنبيه"))
        snapshot("Child: alert was seen")

    with step("The child shares the position, with a standing notice"):
        current, _ = wait_for("مشاركة موقعي")
        while current.switch() is None:
            swipe(down=True)
            current = screen()
        touch(current.switch())
        tap("Allow", scroll=False)
        wait_for("ولي أمرك يرى موقعك")
        wait_query("select count(*) > 0 from locations", "t", 60, "shared position")
        if "موقعك مُشارك مع ولي الأمر" not in notifications(CHILD):
            raise Failure(f"no standing notice; the shade has {notifications(CHILD)}")

    with step("The child allows the position all the time", required=False):
        tap("السماح طوال الوقت")
        tap("Allow all the time", scroll=False)
        time.sleep(1)
        shell("input keyevent 4")
        time.sleep(1)
        open_app(CHILD)
        wait_gone("السماح طوال الوقت")

    with step("Usage and notification counts reach the parent, without any text"):
        shell(f"appops set {CHILD} GET_USAGE_STATS allow")
        shell(f"cmd notification allow_listener {CHILD}/{CHILD}.NotificationMetadataListener")
        time.sleep(4)
        for number in (1, 2):
            shell(f"cmd notification post -t Title e2e{number} 'private words'")
        # Long enough on screen to count as at least one minute of use.
        open_app(PARENT)
        time.sleep(45)
        open_app(CHILD)
        tap("إرسال الآن")
        wait_query("select notification_count >= 2 from app_activity where package_name = 'com.android.shell'", "t", 30, "notification count")
        wait_query(f"select minutes > 0 from app_activity where package_name = '{PARENT}'", "t", 30, "minutes in the parent app")
        if "private words" in run("pg_dump", "--data-only", DATABASE):
            raise Failure("notification text reached the server")
        open_app(PARENT)
        wait_for("Famliy Parent")
        # Android reveals the name of an app to those that may read its notifications.
        wait_for(re.compile(r"^(Shell|com\.android\.shell)$"))
        snapshot("Parent: activity")

    with step("SOS pressed without a connection arrives later with its true time") as details:
        open_app(CHILD)
        wait_for("طلب مساعدة SOS")
        shell("cmd connectivity airplane-mode enable")
        online.clear()  # The cable works in airplane mode too.
        time.sleep(3)
        run("adb", "reverse", "--remove-all", check=False)
        tap("طلب مساعدة SOS")
        time.sleep(2)
        open_app(CHILD)
        wait_for(re.compile("لم يصل التنبيه بعد"))
        time.sleep(20)
        if query("select count(*) from sos_alerts") != "1":
            raise Failure("the alert was sent without a connection")
        online.set()
        shell("cmd connectivity airplane-mode disable")
        seconds = wait_query("select count(*) from sos_alerts", "2", 120, "delayed SOS alert")
        age = float(query("select extract(epoch from now() - max(created_at)) from sos_alerts"))
        details.append(f"arrived {seconds:.0f} s after the connection returned, stamped {age:.0f} s in the past")
        if age < 20:
            raise Failure(f"the alert claims to be only {age:.0f} s old")

    with step("Turning sharing off removes the stored positions"):
        open_app(CHILD)
        current, _ = wait_for("ولي أمرك يرى موقعك")
        touch(current.switch())
        wait_for("موقعك غير مُشارك")
        wait_query("select count(*) from locations", "0", 40, "stored positions")
        if "موقعك مُشارك مع ولي الأمر" in notifications(CHILD):
            raise Failure("the standing notice stayed after sharing was turned off")

    with step("Background jobs ran and are scheduled in both apps", required=False) as details:
        log = run("adb", "logcat", "-d", "-s", "WM-WorkerWrapper", check=False)
        for worker in (f"{CHILD}.SyncWorker", f"{CHILD}.SosWorker", f"{PARENT}.SosCheckWorker"):
            results = re.findall(rf"Worker result (\w+) for Work \[[^\n]*{re.escape(worker)}", log)
            details.append(f"{worker.rsplit('.')[-1]}: {', '.join(results) or 'no result logged'}")
        jobs = shell("dumpsys jobscheduler", check=False)
        for package in (CHILD, PARENT):
            if not re.search(rf"JOB [^\n]*{re.escape(package)}/androidx", jobs):
                raise Failure(f"no job is scheduled for {package}")

    # Nobody has opened the parent's app since the last SOS.
    with step("With the app closed and the phone silent, the background check raises an alarm", required=False) as details:
        shell("input keyevent 3")
        details.append(f"ringer {silence_phone()}")
        if notifications(PARENT) or alarm_sounds():
            raise Failure("the parent was alerted before the check")
        details.append(background_check())
        wait_alarm()
        if notifications(PARENT) != ["Ahmed يطلب المساعدة"]:
            raise Failure(f"the shade has {notifications(PARENT)}")

    with step("Answering a call ends the alarm but keeps the alert", required=False):
        run("adb", "emu", "gsm", "call", CALLER)
        try:
            wait_until(lambda: call_state() == "1", 20, "the call did not arrive")
            if not alarm_sounds():
                raise Failure("there was no alarm when the call arrived")
            wait_until(answered, 30, "the call was not answered")
            wait_until(lambda: not alarm_sounds(), 10, "the alarm goes on during the call")
            if notifications(PARENT) != ["Ahmed يطلب المساعدة"]:
                raise Failure(f"the shade has {notifications(PARENT)}")
        finally:
            run("adb", "emu", "gsm", "cancel", CALLER)
        wait_until(lambda: call_state() == "0", 20, "the call did not end")
        time.sleep(8)  # Android keeps alerts quiet until it has left the call behind.

    with step("The next check raises the alarm again, until the app is opened", required=False) as details:
        details.append(background_check())
        wait_alarm()
        open_app(PARENT)
        wait_until(lambda: not alarm_sounds(), 10, "the alarm goes on although the app is open")
        time.sleep(20)  # Long enough for the open app to look at the server again.
        if alarm_sounds():
            raise Failure("the alarm came back while the app was open")
        if notifications(PARENT) != ["Ahmed يطلب المساعدة"]:
            raise Failure(f"the shade has {notifications(PARENT)}")

    with step("Removing the child erases everything and frees the phone"):
        shell(f"su 0 date @{int(time.time())}; settings put global auto_time 1; cmd audio set-ringer-mode NORMAL", check=False)
        open_app(PARENT)
        tap(re.compile("^حذف Ahmed"))
        tap("حذف", scroll=False)
        wait_for(re.compile("لم تضف طفلاً بعد"))
        wait_query("select (select count(*) from children) + (select count(*) from sos_alerts) + (select count(*) from app_activity)", "0", 10, "remaining data")
        open_app(CHILD)
        wait_for("ربط هذا الهاتف بولي أمرك", seconds=60)


def main():
    server_log = BUILD / "server.log"
    with open(server_log, "w", encoding="utf-8") as output:
        server = subprocess.Popen(
            [sys.executable, str(ROOT / "e2e/server.py"), DATABASE, PORT, str(BUILD / "server.pem"), str(BUILD / "server.key")],
            stdout=output, stderr=subprocess.STDOUT,
        )
        try:
            with contextlib.suppress(Failure, subprocess.TimeoutExpired):
                story()  # The failing step is already in the report.
            passed = publish(server_log)
        finally:
            server.terminate()
    sys.exit(0 if passed else 1)


if __name__ == "__main__":
    main()
