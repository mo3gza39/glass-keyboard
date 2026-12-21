"""
Downloads the public sources into RAW_DIR (not kept in git):
  <lang>_full.txt               full subtitle frequency lists (FrequencyWords, OpenSubtitles 2018; content CC BY-SA 4.0)
  arz.parquet                   Egyptian Arabic web text (FineWeb-2 arz_Arab, ODC-By 1.0), about 1.1 GB
  fra, spa, deu.parquet         French, Spanish and German web text (FineWeb-2, test parts), about 0.2 GB
  eng.parquet                   English web text: 60 parts spread over one file of the FineWeb 10BT sample (ODC-By 1.0)

  python3 fetch.py RAW_DIR
"""
import sys, os, io, urllib.request, concurrent.futures as cf
RAW = sys.argv[1]; os.makedirs(RAW, exist_ok=True)
HF = 'https://huggingface.co/datasets/HuggingFaceFW/'
FILES = {f'{l}_full.txt': f'https://raw.githubusercontent.com/hermitdave/FrequencyWords/master/content/2018/{l}/{l}_full.txt' for l in ('ar', 'en', 'fr', 'es', 'de')}
FILES['arz.parquet'] = HF + 'fineweb-2/resolve/main/data/arz_Arab/train/000_00000.parquet'
for l in ('fra', 'spa', 'deu'): FILES[f'{l}.parquet'] = HF + f'fineweb-2/resolve/main/data/{l}_Latn/test/000_00000.parquet'
for name, url in FILES.items():
    out = os.path.join(RAW, name)
    if os.path.exists(out): print('have', name); continue
    print('downloading', name); urllib.request.urlretrieve(url, out + '.part'); os.replace(out + '.part', out)

class Remote(io.RawIOBase):
    """A file on the web, read in pieces: only the parts asked for are downloaded."""
    def __init__(self, url):
        r = urllib.request.urlopen(urllib.request.Request(url, method='HEAD')); self.url = r.geturl(); self.n = int(r.headers['Content-Length']); self.p = 0
    def seekable(self): return True
    def readable(self): return True
    def tell(self): return self.p
    def seek(self, o, whence=0): self.p = o if whence == 0 else self.p + o if whence == 1 else self.n + o; return self.p
    def read(self, k=-1):
        if k < 0: k = self.n - self.p
        if k == 0: return b''
        d = urllib.request.urlopen(urllib.request.Request(self.url, headers={'Range': f'bytes={self.p}-{self.p + k - 1}'})).read(); self.p += len(d); return d

out = os.path.join(RAW, 'eng.parquet')
if not os.path.exists(out):
    import pyarrow as pa, pyarrow.parquet as pq
    print('downloading eng.parquet'); url = HF + 'fineweb/resolve/main/sample/10BT/000_00000.parquet'
    f = pq.ParquetFile(Remote(url), pre_buffer=False); n = f.num_row_groups
    def part(g): return pq.ParquetFile(Remote(url), metadata=f.metadata).read_row_group(g, columns=['text', 'url'])
    with cf.ThreadPoolExecutor(8) as e: pq.write_table(pa.concat_tables(list(e.map(part, list(range(0, n, max(1, n // 60)))[:60]))), out)
