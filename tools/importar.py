"""Importação assistida. Lê o Sheets e envia ao Spring local."""
import argparse
import json
import os
import re
from pathlib import Path
from urllib.parse import urlencode
from urllib.request import Request, build_opener, HTTPRedirectHandler

class SemRedirecionamento(HTTPRedirectHandler):
    def redirect_request(self, *args):
        return None

def requisicao(url, token, dados=None):
    req = Request(url, data=dados, headers={'Authorization':'Bearer '+token,
                                           'Content-Type':'application/json'})
    with build_opener(SemRedirecionamento).open(req, timeout=60) as resposta:
        return json.load(resposta)

def lote(ranges):
    headers = json.loads(Path(__file__).with_name('modelo.json').read_text(encoding='utf8'))['headers']
    saida = {}
    for i, chave in enumerate(['vagas','eventos']):
        linhas = ranges[i].get('values', [])
        if not linhas or linhas[0] != headers[i]:
            raise ValueError('Cabeçalho incompatível em '+chave)
        saida[chave] = [r + ['']*(len(headers[i])-len(r)) for r in linhas[1:] if any(r)]
    return saida

if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--confirmar', action='store_true')
    args = parser.parse_args()
    id_ = os.environ['SHEET_ID']
    if not re.fullmatch('[A-Za-z0-9_-]+', id_):
        raise ValueError('SHEET_ID inválido')
    query = urlencode({'ranges':["'Página1'!A:V","'Histórico'!A:L"]}, doseq=True)
    url = f'https://sheets.googleapis.com/v4/spreadsheets/{id_}/values:batchGet?{query}'
    dados = lote(requisicao(url, os.environ['SHEETS_TOKEN'])['valueRanges'])
    corpo = json.dumps(dados, ensure_ascii=False).encode()
    api = 'http://127.0.0.1:8080/api/v1/importacoes'
    token = os.environ['VAGAS_TOKEN']
    print(requisicao(api, token, corpo))
    if args.confirmar and input('Importar este lote? [sim/N] ').strip().lower() == 'sim':
        print(requisicao(api+'?confirmar=true', token, corpo))
