"""Adapt the pinned CC BY-SA 4.0 OPRA subset to ADK Audio's graphic bands.

Python 3.10+, standard library. Run from any directory; --check verifies the
checked-in Kotlin and attribution CSV without writing. No network is used.
The input and generated EQ values are CC BY-SA 4.0; see docs/EARPHONE_EQ.ko.md.
"""
import argparse
import cmath
import csv
import hashlib
import io
import json
import math
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
INPUT = ROOT / 'app/src/main/assets/earphone_eq/opra_profiles.json'
KOTLIN = ROOT / 'app/src/main/java/com/adk/audio/data/OpraEarphones.kt'
SOURCES = ROOT / 'docs/EARPHONE_SOURCES.csv'
RATE = 48000
CENTERS = [31.25 * 2**i for i in range(9)]


def coefficients(band):
    kind = band['type']
    frequency, gain, q = (band[k] for k in ('frequency', 'gain_db', 'q'))
    if not all(isinstance(v, (int, float)) and not isinstance(v, bool)
               and math.isfinite(v) for v in (frequency, gain, q)):
        raise ValueError('Non-finite filter')
    if not (0 < frequency < RATE / 2 and 0 < q <= 30 and abs(gain) <= 40):
        raise ValueError('Filter outside supported limits')
    a = 10 ** (gain / 40)
    omega = 2 * math.pi * frequency / RATE
    cosine = math.cos(omega)
    alpha = math.sin(omega) / (2 * q)
    beta = 2 * math.sqrt(a) * alpha
    if kind == 'peak_dip':
        return (1 + alpha*a, -2*cosine, 1-alpha*a), (1+alpha/a, -2*cosine, 1-alpha/a)
    if kind == 'low_shelf':
        return (a*((a+1)-(a-1)*cosine+beta), 2*a*((a-1)-(a+1)*cosine),
                a*((a+1)-(a-1)*cosine-beta)), (
                    (a+1)+(a-1)*cosine+beta, -2*((a-1)+(a+1)*cosine), (a+1)+(a-1)*cosine-beta)
    if kind == 'high_shelf':
        return (a*((a+1)+(a-1)*cosine+beta), -2*a*((a-1)+(a+1)*cosine),
                a*((a+1)+(a-1)*cosine-beta)), (
                    (a+1)-(a-1)*cosine+beta, 2*((a-1)-(a+1)*cosine), (a+1)-(a-1)*cosine-beta)
    raise ValueError('Unsupported filter: ' + kind)


def response(filters, frequency):
    z = cmath.exp(-2j * math.pi * frequency / RATE)
    def poly(values):
        return values[0] + values[1]*z + values[2]*z*z
    return math.fsum(20 * math.log10(abs(poly(b) / poly(a))) for b, a in filters)


def graphic(eq):
    if eq['type'] != 'parametric_eq' or not 1 <= len(eq['parameters']['bands']) <= 32:
        raise ValueError('Unsupported EQ')
    filters = list(map(coefficients, eq['parameters']['bands']))
    result = []
    for center in CENTERS:
        start = math.log2(center / math.sqrt(2))
        end = math.log2(min(8000, center * math.sqrt(2)))
        mean = math.fsum(response(filters, 2 ** (start+(end-start)*i/256))
                         for i in range(257)) / 257
        result.append(round(mean * 10) * 10)
    # OPRA's broadband gain_db is a preamp. The app computes headroom after its
    # own band limits and personal edits, so it must not be added to every band.
    return result


def profile_url(revision, opra_id):
    vendor_product, eq = opra_id.split('::')
    vendor, product = vendor_product.split(':')
    return f'https://github.com/opra-project/OPRA/blob/{revision}/database/vendors/{vendor}/products/{product}/eq/{eq}/info.json'


def render(payload):
    if payload['license'] != 'CC-BY-SA-4.0' or not re.fullmatch('[a-f0-9]{40}', payload['revision']):
        raise ValueError('Unreviewed dataset license or revision')
    lines, seen = [], set()
    table = io.StringIO(newline='')
    writer = csv.writer(table, lineterminator='\n')
    writer.writerow(['id','mode','model','preset_creator','measurement_credit','opra_id',
                     'url','license','source_sha256','adaptation'])
    for p in payload['profiles']:
        key = p['model'] + '/' + p['anc']
        if key in seen or not re.fullmatch('[a-z0-9-]+/(UNSPECIFIED|ON|OFF|AMBIENT)', key):
            raise ValueError('Invalid or duplicate model/mode: ' + key)
        seen.add(key)
        eq = p['eq']
        encoded = json.dumps(eq,sort_keys=True,separators=(',',':'),ensure_ascii=False).encode()
        if hashlib.sha256(encoded).hexdigest() != p['source_sha256']:
            raise ValueError('Source fingerprint mismatch: ' + key)
        condition = (p['product_name'] + ' ' + eq.get('details','')).lower()
        modes = {'ON': r'anc (?:on|mode)', 'OFF': r'anc off|passive mode',
                 'AMBIENT': r'ambient|transparency'}
        if p['anc'] in modes and not re.search(modes[p['anc']], condition):
            raise ValueError('Unspecified source mode: ' + key)
        values = graphic(eq)
        credit = eq['author'] + ' · ' + eq.get('details','')
        args = ', '.join(json.dumps(x,ensure_ascii=False) for x in (p['model'],p['brand'],p['label']))
        lines.append(f'    EarphoneCurve({args}, Anc.{p["anc"]}, {json.dumps(credit,ensure_ascii=False)}, listOf({", ".join(map(str,values))})),')
        writer.writerow([p['model'],p['anc'],p['brand']+' '+p['label'],eq['author'],eq.get('details',''),
                         p['opra_id'],profile_url(payload['revision'],p['opra_id']),payload['license'],
                         p['source_sha256'],'48 kHz RBJ response; octave means; 0.1 dB rounding; app limits'])
    header = '''package com.adk.audio.data

// Generated by tools/earphone_catalog.py from the pinned OPRA subset.
// Adapted EQ data (mB), CC BY-SA 4.0. Copyright (c) 2024 The OPRA Contributors.
// Source, modifications and full licenses: assets/earphone_eq and docs/EARPHONE_EQ.ko.md.
internal val opraEarphones = listOf(
'''
    return {KOTLIN: header+'\n'.join(lines)+'\n)\n', SOURCES: table.getvalue()}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--check', action='store_true')
    args = parser.parse_args()
    payload = json.loads(INPUT.read_text(encoding='utf8'))
    for path, content in render(payload).items():
        if args.check:
            if path.read_bytes() != content.encode('utf8'):
                raise SystemExit('Regenerate: ' + str(path.relative_to(ROOT)))
        else:
            path.write_bytes(content.encode('utf8'))
    print(f'{len(payload["profiles"])} OPRA profiles: '+('verified' if args.check else 'generated'))


if __name__ == '__main__':
    main()
