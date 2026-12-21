"""Gera um painel local sem enviar dados a terceiros."""
import json, sys
from collections import Counter
from html import escape
from pathlib import Path
from openpyxl import load_workbook

modelo = json.loads(Path(__file__).with_name("modelo.json").read_text(encoding="utf8"))
def analisar(abas):
    vagas, eventos, codigos = abas
    for linhas, esperado in zip(abas, modelo["headers"]):
        if list(linhas[0][:len(esperado)]) != esperado:
            raise ValueError("Cabeçalhos diferentes do modelo em " + esperado[0])
    def dados(linhas, chave):
        resultado = {}
        for i, linha in enumerate(linhas[1:], 2):
            if not any(linha): continue
            id_ = str(linha[chave] or '').strip()
            if not id_ or id_ in resultado:
                raise ValueError(f"ID ausente ou repetido na linha {i} de {linhas[0][chave]}")
            resultado[id_] = linha
        return resultado
    v, e, c = dados(vagas,13), dados(eventos,8), dados(codigos,0)
    if any(str(r[0]).strip() not in v for r in e.values()):
        raise ValueError("Evento sem vaga correspondente")
    cards = [('Vagas',len(v)), ('Eventos',len(e))]
    for i in [3,5,7,9]:
        cards.append((vagas[0][i],sum(str(r[i]).strip().upper()=='SIM' for r in v.values())))
    html = """<!doctype html><html lang="pt-BR"><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>Minhas candidaturas</title>
<style>body{margin:auto;padding:4vw;max-width:960px;background:#f3f6fa;color:#163348;font:16px system-ui}
section{display:grid;grid-template-columns:repeat(auto-fit,minmax(145px,1fr));gap:12px}
article,main{background:white;border-radius:14px;padding:18px}strong{display:block;font-size:32px;color:#076960}
main{margin-top:18px}p{display:flex;justify-content:space-between;gap:12px;margin-bottom:4px}
meter{width:100%;height:16px}small{color:#456}</style><h1>Minhas candidaturas</h1>
<small>Contagens da planilha • Cada indicador SIM é contado separadamente.</small><section>"""
    html += ''.join(f'<article>{escape(k)}<strong>{n}</strong></article>' for k,n in cards)+'</section>'
    for nome, linhas, i in [('Processo',v,15),('Disponibilidade',v,14),('Evento',e,2)]:
        html += f'<main><h2>{nome} · {len(linhas)}</h2>'
        for codigo,n in Counter(r[i] for r in linhas.values()).most_common():
            if codigo not in c or c[codigo][1]!=nome:
                raise ValueError(f"Código inválido em {nome}: {codigo}")
            label = escape(f"{codigo} · {c[codigo][2]}")
            html += f'<p>{label}<b>{n}</b></p><meter value="{n}" max="{len(linhas)}"></meter>'
        html += '</main>'
    return html+'</html>'

if __name__ == '__main__':
    wb = load_workbook(sys.argv[1],read_only=True,data_only=True)
    abas = [list(wb[n].values) for n in ['Página1','Histórico','Códigos']]
    Path('painel.html').write_text(analisar(abas),encoding='utf8')
