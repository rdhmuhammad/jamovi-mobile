"""Headless HTML-to-PDF Export Strategy for Non-Electron Server Deployments (JM-104).

Replaces ``Server._pdfify`` Electron ``stdin``/``stdout`` IPC when running as a
dedicated Linux HTTPS server. Supports:
  - ``chromium``: headless Chromium/Chrome/Edge ``--print-to-pdf``
  - ``weasyprint``: WeasyPrint library when installed
  - ``builtin``: zero-dependency pure-Python ``%PDF-1.4`` APA report renderer
  - ``client_delegated``: explicit 501 response instructing Android client PDF print
  - ``auto`` (default): tries ``chromium`` -> ``weasyprint`` -> ``builtin``
"""

from __future__ import annotations

import asyncio
import importlib.util
import os
import shutil
import tempfile
import textwrap
from html.parser import HTMLParser
from pathlib import Path


class ClientPdfDelegatedError(Exception):
    """Raised when PDF generation is explicitly delegated to the mobile client."""


_CHROMIUM_CANDIDATES = (
    'chromium',
    'chromium-browser',
    'google-chrome',
    'google-chrome-stable',
    'msedge',
    '/usr/bin/chromium',
    '/usr/bin/chromium-browser',
    '/usr/bin/google-chrome',
)


def find_chromium_binary(explicit_bin: str | None = None) -> str | None:
    if explicit_bin:
        resolved = shutil.which(explicit_bin) or (explicit_bin if os.path.isfile(explicit_bin) else None)
        return resolved
    for candidate in _CHROMIUM_CANDIDATES:
        resolved = shutil.which(candidate)
        if resolved:
            return resolved
        if os.path.isfile(candidate):
            return candidate
    return None


async def _render_with_chromium(html_path: str, chromium_bin: str, timeout: float) -> bytes:
    fd, out_pdf = tempfile.mkstemp(suffix='.pdf')
    os.close(fd)
    try:
        os.remove(out_pdf)
    except OSError:
        pass

    file_uri = Path(os.path.abspath(html_path)).as_uri()
    args = [
        chromium_bin,
        '--headless',
        '--disable-gpu',
        '--no-sandbox',
        '--disable-dev-shm-usage',
        '--no-pdf-header-footer',
        f'--print-to-pdf={out_pdf}',
        file_uri,
    ]
    try:
        proc = await asyncio.create_subprocess_exec(
            *args,
            stdout=asyncio.subprocess.PIPE,
            stderr=asyncio.subprocess.PIPE,
        )
        try:
            _stdout, stderr = await asyncio.wait_for(proc.communicate(), timeout=timeout)
        except asyncio.TimeoutError as exc:
            proc.kill()
            await proc.communicate()
            raise RuntimeError('Headless Chromium PDF export timed out') from exc

        if proc.returncode != 0 or not os.path.isfile(out_pdf):
            err_msg = stderr.decode('utf-8', errors='replace').strip()
            raise RuntimeError(f'Headless Chromium failed (rc={proc.returncode}): {err_msg}')

        with open(out_pdf, 'rb') as f:
            data = f.read()
        if not data.startswith(b'%PDF-'):
            raise RuntimeError('Chromium output is not a valid PDF')
        return data
    finally:
        if os.path.exists(out_pdf):
            try:
                os.remove(out_pdf)
            except OSError:
                pass


async def _render_with_weasyprint(html_path: str) -> bytes:
    import weasyprint  # type: ignore[import-not-found]

    loop = asyncio.get_running_loop()

    def _build() -> bytes:
        return weasyprint.HTML(filename=html_path).write_pdf()

    return await loop.run_in_executor(None, _build)


# -- Zero-dependency pure-Python %PDF-1.4 APA HTML renderer -------------------


class _HtmlReportParser(HTMLParser):
    """Extracts structured headings, paragraphs, code blocks, and APA tables."""

    def __init__(self):
        super().__init__()
        self.blocks: list[tuple[str, object]] = []
        self._skip_depth = 0
        self._current_tag: str | None = None
        self._text_buf: list[str] = []
        self._in_table = False
        self._table_rows: list[tuple[bool, list[str]]] = []
        self._current_row: list[str] = []
        self._row_is_header = False
        self._in_cell = False
        self._cell_buf: list[str] = []

    def _flush_text(self, kind: str) -> None:
        raw = ''.join(self._text_buf)
        self._text_buf.clear()
        text = raw if kind == 'pre' else ' '.join(raw.split())
        if text:
            self.blocks.append((kind, text))

    def handle_starttag(self, tag: str, attrs) -> None:
        _ = attrs
        t = tag.lower()
        if t in ('script', 'style', 'head', 'noscript'):
            self._skip_depth += 1
            return
        if self._skip_depth > 0:
            return

        if t == 'table':
            self._flush_text(self._current_tag or 'p')
            self._in_table = True
            self._table_rows = []
        elif self._in_table and t == 'tr':
            self._current_row = []
            self._row_is_header = False
        elif self._in_table and t in ('th', 'td'):
            self._in_cell = True
            self._cell_buf = []
            if t == 'th':
                self._row_is_header = True
        elif t in ('h1', 'h2', 'h3', 'h4', 'p', 'pre', 'li', 'div'):
            if self._text_buf:
                self._flush_text(self._current_tag or 'p')
            self._current_tag = t
        elif t == 'br':
            if self._in_cell:
                self._cell_buf.append(' ')
            else:
                self._text_buf.append('\n')

    def handle_endtag(self, tag: str) -> None:
        t = tag.lower()
        if t in ('script', 'style', 'head', 'noscript'):
            if self._skip_depth > 0:
                self._skip_depth -= 1
            return
        if self._skip_depth > 0:
            return

        if self._in_table and t in ('th', 'td'):
            cell_text = ' '.join(''.join(self._cell_buf).split())
            self._current_row.append(cell_text)
            self._cell_buf.clear()
            self._in_cell = False
        elif self._in_table and t == 'tr':
            if self._current_row:
                self._table_rows.append((self._row_is_header, list(self._current_row)))
            self._current_row = []
        elif self._in_table and t == 'table':
            if self._table_rows:
                self.blocks.append(('table', list(self._table_rows)))
            self._table_rows = []
            self._in_table = False
        elif t in ('h1', 'h2', 'h3', 'h4', 'p', 'pre', 'li', 'div'):
            self._flush_text(t)
            self._current_tag = None

    def handle_data(self, data: str) -> None:
        if self._skip_depth > 0:
            return
        if self._in_cell:
            self._cell_buf.append(data)
        else:
            self._text_buf.append(data)

    def close(self) -> None:
        super().close()
        if self._text_buf:
            self._flush_text(self._current_tag or 'p')


def _pdf_escape(text: str) -> str:
    # Encode WinAnsi / Latin-1 safe characters, replacing unsupported glyphs cleanly
    safe = text.encode('cp1252', errors='replace').decode('cp1252')
    return safe.replace('\\', '\\\\').replace('(', '\\(').replace(')', '\\)')


def render_html_to_pdf_builtin(html_bytes: bytes) -> bytes:
    """Render Jamovi results HTML into a valid multi-page A4 ``%PDF-1.4`` file."""
    html_str = html_bytes.decode('utf-8', errors='replace')
    parser = _HtmlReportParser()
    parser.feed(html_str)
    parser.close()

    blocks = parser.blocks or [('p', 'Jamovi Statistical Report')]

    page_w, page_h = 595.28, 841.89  # A4 points
    margin_x = 48.0
    top_y = page_h - 52.0
    bottom_y = 52.0
    usable_w = page_w - 2 * margin_x

    pages: list[list[str]] = [[]]
    y = top_y

    def ensure_space(needed: float) -> None:
        nonlocal y
        if y - needed < bottom_y:
            pages.append([])
            y = top_y

    def draw_text(font: str, size: float, x: float, y_pos: float, txt: str) -> None:
        pages[-1].append(f'BT /{font} {size:.1f} Tf {x:.2f} {y_pos:.2f} Td ({_pdf_escape(txt)}) Tj ET')

    def draw_rule(x1: float, x2: float, y_pos: float, width: float = 0.75) -> None:
        pages[-1].append(f'{width:.2f} w {x1:.2f} {y_pos:.2f} m {x2:.2f} {y_pos:.2f} l S')

    for kind, content in blocks:
        if kind in ('h1', 'h2', 'h3', 'h4'):
            size = {'h1': 16.0, 'h2': 13.5, 'h3': 11.5, 'h4': 10.5}[kind]
            y -= 6.0
            for line in textwrap.wrap(str(content), width=max(30, int(usable_w / (size * 0.52)))) or ['']:
                ensure_space(size + 6.0)
                draw_text('F2', size, margin_x, y, line)
                y -= size + 5.0
            y -= 2.0

        elif kind == 'pre':
            y -= 4.0
            for raw_line in str(content).splitlines() or ['']:
                for line in textwrap.wrap(raw_line, width=82, replace_whitespace=False) or ['']:
                    ensure_space(12.0)
                    draw_text('F3', 8.5, margin_x + 6.0, y, line)
                    y -= 11.0
            y -= 4.0

        elif kind == 'table':
            rows: list[tuple[bool, list[str]]] = content  # type: ignore[assignment]
            n_cols = max((len(r[1]) for r in rows), default=1)
            col_w = usable_w / max(1, n_cols)
            max_chars = max(6, int(col_w / 4.8) - 2)

            ensure_space(28.0)
            y -= 4.0
            draw_rule(margin_x, margin_x + usable_w, y + 9.0, 1.0)

            for idx, (is_hdr, cells) in enumerate(rows):
                ensure_space(16.0)
                font = 'F2' if is_hdr else 'F1'
                for c_idx, cell in enumerate(cells):
                    clipped = cell if len(cell) <= max_chars else (cell[: max_chars - 1] + '...')
                    draw_text(font, 8.8, margin_x + c_idx * col_w + 2.0, y, clipped)
                y -= 13.0
                if is_hdr or (idx == 0 and len(rows) > 1):
                    draw_rule(margin_x, margin_x + usable_w, y + 9.0, 0.5)

            draw_rule(margin_x, margin_x + usable_w, y + 9.0, 1.0)
            y -= 8.0

        else:
            prefix = '- ' if kind == 'li' else ''
            text = prefix + str(content)
            for line in textwrap.wrap(text, width=90) or ['']:
                ensure_space(14.0)
                draw_text('F1', 10.0, margin_x, y, line)
                y -= 13.0
            y -= 3.0

    # Assemble PDF objects:
    # 1: Catalog, 2: Pages, 3: Helvetica (F1), 4: Helvetica-Bold (F2), 5: Courier (F3)
    # Then pairs of (Page object, Content stream object)
    objects: list[bytes] = []

    def add_obj(body: bytes) -> int:
        objects.append(body)
        return len(objects)

    add_obj(b'<< /Type /Catalog /Pages 2 0 R >>')
    add_obj(b'')  # placeholder for /Pages
    f1_id = add_obj(b'<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>')
    f2_id = add_obj(b'<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica-Bold /Encoding /WinAnsiEncoding >>')
    f3_id = add_obj(b'<< /Type /Font /Subtype /Type1 /BaseFont /Courier /Encoding /WinAnsiEncoding >>')

    page_ids: list[int] = []
    for cmds in pages:
        stream_bytes = '\n'.join(cmds).encode('cp1252', errors='replace')
        content_id = add_obj(
            f'<< /Length {len(stream_bytes)} >>\nstream\n'.encode('ascii')
            + stream_bytes
            + b'\nendstream'
        )
        page_dict = (
            f'<< /Type /Page /Parent 2 0 R '
            f'/MediaBox [0 0 {page_w:.2f} {page_h:.2f}] '
            f'/Resources << /Font << /F1 {f1_id} 0 R /F2 {f2_id} 0 R /F3 {f3_id} 0 R >> >> '
            f'/Contents {content_id} 0 R >>'
        ).encode('ascii')
        page_ids.append(add_obj(page_dict))

    kids = ' '.join(f'{pid} 0 R' for pid in page_ids)
    objects[1] = f'<< /Type /Pages /Kids [{kids}] /Count {len(page_ids)} >>'.encode('ascii')

    out = bytearray(b'%PDF-1.4\n%\xe2\xe3\xcf\xd3\n')
    offsets = [0]
    for idx, obj_body in enumerate(objects, start=1):
        offsets.append(len(out))
        out.extend(f'{idx} 0 obj\n'.encode('ascii'))
        out.extend(obj_body)
        out.extend(b'\nendobj\n')

    xref_pos = len(out)
    out.extend(f'xref\n0 {len(objects) + 1}\n'.encode('ascii'))
    out.extend(b'0000000000 65535 f \n')
    for off in offsets[1:]:
        out.extend(f'{off:010d} 00000 n \n'.encode('ascii'))

    out.extend(
        f'trailer\n<< /Size {len(objects) + 1} /Root 1 0 R >>\nstartxref\n{xref_pos}\n%%EOF\n'.encode('ascii')
    )
    return bytes(out)


async def render_html_file_to_pdf(
    html_path: str,
    *,
    backend: str = 'auto',
    timeout: float = 30.0,
    chromium_bin: str | None = None,
) -> bytes:
    mode = (backend or 'auto').strip().lower()
    if mode == 'client_delegated':
        raise ClientPdfDelegatedError('PDF export is delegated to the mobile client')

    if mode in ('chromium', 'auto'):
        resolved_chromium = find_chromium_binary(chromium_bin)
        if resolved_chromium:
            try:
                return await _render_with_chromium(html_path, resolved_chromium, timeout)
            except Exception:
                if mode == 'chromium':
                    raise
        elif mode == 'chromium':
            raise RuntimeError('Headless Chromium binary not found on PATH')

    if mode in ('weasyprint', 'auto'):
        if importlib.util.find_spec('weasyprint') is not None:
            try:
                return await _render_with_weasyprint(html_path)
            except Exception:
                if mode == 'weasyprint':
                    raise
        elif mode == 'weasyprint':
            raise RuntimeError('weasyprint package is not installed')

    if mode in ('builtin', 'auto'):
        with open(html_path, 'rb') as f:
            raw_html = f.read()
        loop = asyncio.get_running_loop()
        return await loop.run_in_executor(None, render_html_to_pdf_builtin, raw_html)

    raise ValueError(f'Unsupported JAMOVI_PDF_BACKEND: {mode}')
