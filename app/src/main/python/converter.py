"""
Bridge entre Kotlin (Chaquopy) y la librería nsz.

Todas las funciones públicas retornan dict serializable a través del puente
Chaquopy → JSON-friendly para que el Worker en Kotlin pueda mapearlo a su
sealed class ConversionResult.

Estilo de retorno:
  {"success": bool, ...}        para operaciones que pueden fallar
  {"valid": bool, ...}          para validaciones
"""

import inspect
import os
import re
import shutil
import sys
import time
import traceback
from pathlib import Path


# Defaults seguros para cualquier param que aparezca en la firma de
# NszDecompressor.decompress(). nsz cambió la firma varias veces entre versiones
# (3.x → 4.x → ramas con nuevos params como `pleaseNoPrint`, `overwrite`, etc.),
# así que introspectamos la función y pasamos solo lo que existe.
_DECOMPRESS_DEFAULTS = {
    # nombres conocidos para input/output
    "filePath": "__INPUT__", "file": "__INPUT__", "file_path": "__INPUT__",
    "nsz_path": "__INPUT__", "input_path": "__INPUT__",
    "outputDir": "__OUTPUT__", "output_dir": "__OUTPUT__",
    "outputPath": "__OUTPUT__", "output": "__OUTPUT__",
    # flags habituales
    "fixPadding": False, "fix_padding": False,
    "statusReportInfo": None, "status_report_info": None,
    # pleaseNoPrint debe ser None o un ThreadSafeCounter — bool revienta con
    # AttributeError: 'bool' object has no attribute 'value'
    "pleaseNoPrint": None, "please_no_print": None, "quiet": None,
    "overwrite": True,
    "threads": 1, "thread_count": 1,
    "verify": False,
    "removeSource": False, "remove_source": False,
    "deleteSource": False, "delete_source": False,
    "BlockSize": 16384,
}


def _call_decompress(fn, nsz_path: str, output_dir: str):
    """Llama fn con los params correctos según su firma actual.

    nsz internamente usa pathlib.Path (filePath.suffix, etc.) así que aunque
    nuestra interfaz usa strings, convertimos a Path antes de delegar.
    """
    input_p = Path(nsz_path)
    output_p = Path(output_dir)

    try:
        sig = inspect.signature(fn)
    except (TypeError, ValueError):
        fn(input_p, output_p, False, None)
        return

    kwargs = {}
    for name, param in sig.parameters.items():
        if param.kind in (inspect.Parameter.VAR_POSITIONAL, inspect.Parameter.VAR_KEYWORD):
            continue
        if name in _DECOMPRESS_DEFAULTS:
            v = _DECOMPRESS_DEFAULTS[name]
            if v == "__INPUT__":
                kwargs[name] = input_p
            elif v == "__OUTPUT__":
                kwargs[name] = output_p
            else:
                kwargs[name] = v
        elif param.default is inspect.Parameter.empty:
            kwargs[name] = None
    fn(**kwargs)


_REQUIRED_KEYS = ("master_key_00", "aes_kek_generation_source")
_KEY_LINE = re.compile(r"^\s*([a-zA-Z0-9_]+)\s*=\s*([0-9a-fA-F]+)\s*$")


def _switch_dir() -> Path:
    home = Path(os.path.expanduser("~"))
    d = home / ".switch"
    d.mkdir(parents=True, exist_ok=True)
    return d


def validate_keys(keys_path: str) -> dict:
    result = {
        "valid": False,
        "error": "",
        "key_count": 0,
        "has_title_keys": False,
    }
    try:
        if not keys_path or not os.path.exists(keys_path):
            result["error"] = "file_not_found"
            return result

        if os.path.getsize(keys_path) == 0:
            result["error"] = "empty_file"
            return result

        found_keys = set()
        total = 0
        with open(keys_path, "r", encoding="utf-8", errors="ignore") as fh:
            for raw in fh:
                m = _KEY_LINE.match(raw)
                if not m:
                    continue
                name = m.group(1).lower()
                found_keys.add(name)
                total += 1

        missing = [k for k in _REQUIRED_KEYS if k not in found_keys]
        if missing:
            result["error"] = "missing:" + ",".join(missing)
            result["key_count"] = total
            return result

        result["valid"] = True
        result["key_count"] = total
        result["has_title_keys"] = any(k.startswith("titlekey_") for k in found_keys)
        return result
    except Exception as exc:
        result["error"] = f"exception:{exc.__class__.__name__}:{exc}"
        return result


def setup_keys(keys_path: str) -> str:
    try:
        if not os.path.exists(keys_path):
            return "keys_file_not_found"
        target = _switch_dir() / "prod.keys"
        shutil.copyfile(keys_path, str(target))
        return ""
    except Exception as exc:
        return f"setup_failed:{exc.__class__.__name__}:{exc}"


def get_file_info(nsz_path: str) -> dict:
    info = {"size_bytes": 0, "estimated_nsp_size": 0, "name": "", "exists": False}
    try:
        if not os.path.exists(nsz_path):
            return info
        size = os.path.getsize(nsz_path)
        info["size_bytes"] = size
        info["estimated_nsp_size"] = int(size * 1.35)
        info["name"] = os.path.basename(nsz_path)
        info["exists"] = True
    except Exception:
        pass
    return info


def _resolve_output(input_path: str, output_dir: str, exts=(".nsp", ".xci")) -> str:
    """Encuentra el archivo generado en output_dir. nsz lo nombra como el input."""
    base = os.path.splitext(os.path.basename(input_path))[0]
    for ext in exts:
        candidate = os.path.join(output_dir, base + ext)
        if os.path.exists(candidate):
            return candidate
    # Fallback: el archivo más reciente con alguna de las extensiones
    try:
        found = [f for f in os.listdir(output_dir) if f.lower().endswith(tuple(exts))]
        if found:
            found.sort(key=lambda f: os.path.getmtime(os.path.join(output_dir, f)), reverse=True)
            return os.path.join(output_dir, found[0])
    except OSError:
        pass
    return ""


# ---------------------------------------------------------------------------
# Keys: desde nsz 5.0.0 las keys ya no se cargan al importar el módulo, hay que
# cargarlas explícitamente. Keys.load_default() usa sys.argv[0], que en
# Chaquopy puede no existir, así que llamamos Keys.load() con la ruta directa.
# ---------------------------------------------------------------------------
_loaded_keys_sig = None


def _ensure_keys_loaded():
    """Carga ~/.switch/prod.keys en nsz si cambió desde la última carga.

    Retorna "" si OK, o un código de error."""
    global _loaded_keys_sig
    keys_path = _switch_dir() / "prod.keys"
    if not keys_path.is_file():
        return "keys_not_configured"
    st = keys_path.stat()
    sig = (st.st_size, st.st_mtime_ns)
    if sig == _loaded_keys_sig:
        return ""
    from nsz.nut import Keys
    ok = Keys.load(str(keys_path))
    if not ok:
        # Si hay revisiones incorrectas pero alguna cargó, nsz igual puede
        # procesar títulos viejos: solo fallamos si no cargó ninguna.
        revs = getattr(Keys, "loaded_keys_revisions", [])
        if not revs:
            return "keys_outdated_or_invalid"
    _loaded_keys_sig = sig
    return ""


def decompress_nsz(nsz_path: str, output_dir: str) -> dict:
    result = {
        "success": False,
        "output_path": "",
        "error": "",
        "duration_seconds": 0.0,
        "stdout": "",
        "stderr": "",
    }

    start = time.perf_counter()

    if not os.path.exists(nsz_path):
        result["error"] = "input_not_found"
        return result

    if os.path.getsize(nsz_path) == 0:
        result["error"] = "input_empty"
        return result

    os.makedirs(output_dir, exist_ok=True)

    # Captura de stdout/stderr para logs en el Worker
    from io import StringIO
    buf_out, buf_err = StringIO(), StringIO()
    old_out, old_err = sys.stdout, sys.stderr
    sys.stdout, sys.stderr = buf_out, buf_err

    try:
        try:
            from nsz import NszDecompressor
        except ImportError as ie:
            result["error"] = f"nsz_import_failed:{ie}"
            return result

        key_err = _ensure_keys_loaded()
        if key_err:
            result["error"] = key_err
            return result

        try:
            try:
                sig_str = str(inspect.signature(NszDecompressor.decompress))
                print(f"[nsz] using signature: decompress{sig_str}", file=sys.stderr)
            except Exception:
                pass
            _call_decompress(NszDecompressor.decompress, nsz_path, output_dir)
        except FileNotFoundError:
            result["error"] = "input_not_found"
            return result
        except PermissionError as pe:
            result["error"] = f"permission_denied:{pe}"
            return result
        except Exception as exc:
            msg = str(exc).lower()
            if "key" in msg or "decrypt" in msg or "master_key" in msg:
                result["error"] = "keys_outdated_or_invalid"
            else:
                result["error"] = f"nsz_failed:{exc.__class__.__name__}:{exc}"
            result["stderr"] = buf_err.getvalue()[-4096:]
            return result

        output_path = _resolve_output(nsz_path, output_dir, (".nsp", ".xci"))
        if not output_path:
            result["error"] = "output_not_found"
            return result

        result["success"] = True
        result["output_path"] = output_path
        return result
    except Exception:
        result["error"] = "unhandled:" + traceback.format_exc().splitlines()[-1][:200]
        return result
    finally:
        sys.stdout, sys.stderr = old_out, old_err
        result["stdout"] = buf_out.getvalue()[-4096:]
        if not result["stderr"]:
            result["stderr"] = buf_err.getvalue()[-4096:]
        result["duration_seconds"] = round(time.perf_counter() - start, 3)


# ---------------------------------------------------------------------------
# Compresión NSP/XCI -> NSZ/XCZ
#
# nsz.BlockCompressor reparte los bloques entre workers con
# multiprocessing.Process + Manager(). En una app Android (proceso de ART con
# muchos threads) hacer fork() no es seguro y Chaquopy no soporta
# multiprocessing, así que reemplazamos Process/Manager por equivalentes con
# threads. zstandard libera el GIL al comprimir, así que los threads escalan
# bien en todos los núcleos.
# ---------------------------------------------------------------------------
import queue as _queue
import threading as _threading


class _Value:
    def __init__(self, value):
        self.value = value


class _ThreadManager:
    """Sustituto de multiprocessing.Manager() con objetos en memoria."""

    def __init__(self):
        self.queues = []
        self.values = []

    def list(self):
        return []

    def Queue(self, maxsize=0):
        q = _queue.Queue(maxsize)
        self.queues.append(q)
        return q

    def Value(self, _typecode, value):
        v = _Value(value)
        self.values.append(v)
        return v

    def Lock(self):
        return _threading.Lock()


class _ThreadProcess:
    """Sustituto de multiprocessing.Process basado en threading.Thread."""

    def __init__(self, target=None, args=(), kwargs=None, **_ignored):
        self._t = _threading.Thread(target=target, args=args, kwargs=kwargs or {}, daemon=True)

    def start(self):
        self._t.start()

    def join(self, timeout=None):
        self._t.join(timeout)

    def is_alive(self):
        return self._t.is_alive()

    def terminate(self):
        # Los threads no se pueden matar; _shutdown_workers los libera.
        pass


_created_managers = []
_created_workers = []


def _make_manager():
    m = _ThreadManager()
    _created_managers.append(m)
    return m


def _make_process(*args, **kwargs):
    p = _ThreadProcess(*args, **kwargs)
    _created_workers.append(p)
    return p


def _patch_block_compressor():
    import nsz.BlockCompressor as bc
    bc.Manager = _make_manager
    bc.Process = _make_process
    return bc


def _shutdown_workers():
    """Libera workers que quedaron esperando (p.ej. si nsz abortó a mitad)."""
    for m in _created_managers:
        # compressBlockTask sale del loop si pleaseKillYourself > 0
        for v in m.values:
            v.value = max(int(v.value or 0), 1)
        for q in m.queues:
            for _ in range(64):
                try:
                    q.put_nowait(None)
                except _queue.Full:
                    break
    for p in _created_workers:
        p.join(timeout=2.0)
    _created_managers.clear()
    _created_workers.clear()


class _ProgressReport:
    """Recibe statusReport[id] = [leído, escrito, tamaño_nca, paso] de nsz.

    Pasar este objeto además desactiva las barras de enlighten (no hay tty)."""

    def __init__(self, total_bytes):
        self.total = max(int(total_bytes), 1)
        self.done_ncas = 0
        self.cur_size = None
        self.cur_read = 0
        self.written = 0
        self.lock = _threading.Lock()

    def __setitem__(self, _key, value):
        try:
            read, written, size, _step = value
        except Exception:
            return
        with self.lock:
            if self.cur_size is not None and size != self.cur_size:
                self.done_ncas += self.cur_size
            elif self.cur_size is not None and read < self.cur_read:
                # Otro NCA del mismo tamaño
                self.done_ncas += self.cur_size
            self.cur_size = size
            self.cur_read = read
            self.written = written

    def fraction(self):
        with self.lock:
            return min((self.done_ncas + self.cur_read) / self.total, 1.0)


_progress = None
_phase = "idle"


def get_progress() -> dict:
    """Consultado por Kotlin desde otro thread mientras comprime."""
    p = _progress
    return {
        "phase": _phase,
        "fraction": float(p.fraction()) if p else 0.0,
    }


_KEY_ERROR_HINTS = (
    "outdated keys", "can't be decrypted", "missing title key",
    "invalid section key", "missingkeyerror", "master_key",
)


def compress_file(input_path: str, output_dir: str, level: int = 18,
                  threads: int = 4, verify: bool = True) -> dict:
    """Comprime un .nsp/.xci a .nsz/.xcz con block compression (como nsz -C -B)."""
    global _progress, _phase
    result = {
        "success": False,
        "output_path": "",
        "error": "",
        "duration_seconds": 0.0,
        "stdout": "",
        "stderr": "",
    }
    start = time.perf_counter()

    if not os.path.exists(input_path):
        result["error"] = "input_not_found"
        return result
    size = os.path.getsize(input_path)
    if size == 0:
        result["error"] = "input_empty"
        return result
    suffix = Path(input_path).suffix.lower()
    if suffix not in (".nsp", ".xci"):
        result["error"] = "unsupported_input:" + suffix
        return result

    os.makedirs(output_dir, exist_ok=True)
    level = max(1, min(int(level), 22))
    threads = max(1, int(threads))

    from io import StringIO
    buf_out, buf_err = StringIO(), StringIO()
    old_out, old_err = sys.stdout, sys.stderr
    sys.stdout, sys.stderr = buf_out, buf_err

    _progress = _ProgressReport(size)
    _phase = "compressing"
    try:
        key_err = _ensure_keys_loaded()
        if key_err:
            result["error"] = key_err
            return result

        try:
            bc = _patch_block_compressor()
        except ImportError as ie:
            result["error"] = f"nsz_import_failed:{ie}"
            return result

        # blockCompress() despacha por filePath.suffix (case sensitive, así que
        # "Game.NSP" no haría nada): llamamos directo al compresor correcto.
        in_p = Path(input_path)
        out_ext = ".nsz" if suffix == ".nsp" else ".xcz"
        compress_fn = bc.blockCompressNsp if suffix == ".nsp" else bc.blockCompressXci
        print(f"[nsz] block compress level={level} threads={threads} -> {out_ext}", file=sys.stderr)
        try:
            compress_fn(
                in_p,
                level,
                False,          # keep: descarta fragmentos delta, igual que nsz por defecto
                False,          # fixPadding
                False,          # useLongDistanceMode
                20,             # blockSizeExponent: 2^20 = 1 MiB (default de nsz)
                Path(output_dir),
                threads,
                _progress,      # statusReport
                0,
            )
        except Exception as exc:
            msg = (str(exc) + exc.__class__.__name__).lower()
            if any(h in msg for h in _KEY_ERROR_HINTS):
                result["error"] = "keys_outdated_or_invalid"
            else:
                result["error"] = f"nsz_failed:{exc.__class__.__name__}:{exc}"
            return result
        finally:
            _shutdown_workers()

        output_path = _resolve_output(str(in_p), output_dir, (out_ext,))
        if not output_path or os.path.getsize(output_path) == 0:
            # blockCompressNsp atrapa sus propias excepciones, imprime el
            # traceback y borra el archivo parcial: miramos el log.
            log = (buf_out.getvalue() + buf_err.getvalue()).lower()
            if any(h in log for h in _KEY_ERROR_HINTS):
                result["error"] = "keys_outdated_or_invalid"
            else:
                result["error"] = "output_not_found"
            return result

        if verify:
            _phase = "verifying"
            print(f"[nsz] verifying {output_path}", file=sys.stderr)
            try:
                from nsz.Decompressor import verify as nsz_verify
                # Sin --keep, nsz usa quick-verify: valida los hashes de
                # cada NCA (no el SHA256 del NSP completo).
                nsz_verify(Path(output_path), False, True, False, None)
            except Exception as exc:
                try:
                    os.remove(output_path)
                except OSError:
                    pass
                result["error"] = f"verify_failed:{exc.__class__.__name__}:{exc}"
                return result

        result["success"] = True
        result["output_path"] = output_path
        return result
    except Exception:
        result["error"] = "unhandled:" + traceback.format_exc().splitlines()[-1][:200]
        return result
    finally:
        _phase = "idle"
        _progress = None
        sys.stdout, sys.stderr = old_out, old_err
        result["stdout"] = buf_out.getvalue()[-4096:]
        if not result["stderr"]:
            result["stderr"] = buf_err.getvalue()[-4096:]
        result["duration_seconds"] = round(time.perf_counter() - start, 3)


def nsz_version() -> str:
    try:
        import nsz
        return getattr(nsz, "__version__", "unknown")
    except Exception:
        return "unavailable"
