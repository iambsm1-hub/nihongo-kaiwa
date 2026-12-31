"""학습 화면(index.html)과 자바스크립트 파일을 앱에서 쓸 파일 하나로 묶는다."""
import re, sys, pathlib
src = pathlib.Path(sys.argv[1]); here = pathlib.Path(__file__).parent
h = re.sub(r'<link[^>]*fonts\.(googleapis|gstatic)[^>]*>', '', src.read_text(encoding='utf-8'))
def inline(m):
    js = (src.parent / m[1]).read_text(encoding='utf-8')
    assert '</script' not in js and '<!--' not in js, m[1]
    return '<script>\n' + js + '\n</script>'
h, n = re.subn(r'<script src="([\w.]+)"></script>', inline, h)
assert n == 13, n
i = h.index('<script>')
h = h[:i] + '<script>\n' + (here / 'app.js').read_text(encoding='utf-8') + '\n</script>' + h[i:]
assert 'src="' not in h.split('<body')[0]
pathlib.Path(sys.argv[2]).write_text(h, encoding='utf-8')
