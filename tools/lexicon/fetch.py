"""
Downloads the public sources into RAW_DIR (not kept in git):
  ar_full.txt      full Arabic subtitle frequency list (FrequencyWords, OpenSubtitles 2018; content CC BY-SA 4.0)
  arz.parquet      Egyptian Arabic web text (FineWeb-2 arz_Arab, ODC-By 1.0), about 1.1 GB

  python3 fetch.py RAW_DIR
"""
import sys, os, urllib.request
RAW = sys.argv[1]; os.makedirs(RAW, exist_ok=True)
FILES = {
    'ar_full.txt': 'https://raw.githubusercontent.com/hermitdave/FrequencyWords/master/content/2018/ar/ar_full.txt',
    'arz.parquet': 'https://huggingface.co/datasets/HuggingFaceFW/fineweb-2/resolve/main/data/arz_Arab/train/000_00000.parquet',
}
for name, url in FILES.items():
    out = os.path.join(RAW, name)
    if os.path.exists(out): print('have', name); continue
    print('downloading', name); urllib.request.urlretrieve(url, out + '.part'); os.replace(out + '.part', out)
