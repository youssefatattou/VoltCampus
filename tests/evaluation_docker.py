"""Lancer depuis une machine avec Python 3 et la pile Docker Compose démarrée."""
import json
import subprocess
from pathlib import Path

root = Path(__file__).resolve().parents[1]
# Charger l'évaluateur du projet et lire l'extrait figé depuis l'entrée standard.
code = (root / 'prediction' / 'evaluer.py').read_text(encoding='utf-8')
code = code.split('if __name__ == "__main__":')[0]
code += """
import sys
from tempfile import TemporaryDirectory
with TemporaryDirectory() as tmp:
    archive = Path(tmp) / 'echantillon.csv'
    archive.write_text(sys.stdin.read(), encoding='utf-8')
    print(json.dumps(evaluate(archive)))
"""
result = subprocess.run(
    ['docker', 'compose', 'exec', '-T', 'prediction', 'python', '-c', code],
    check=True, input=(root / 'docs' / 'echantillon.csv').read_bytes(),
    stdout=subprocess.PIPE, cwd=root,
)
actual = json.loads(result.stdout)
print(json.dumps(actual, indent=2))
ref = json.loads((root / 'docs' / 'evaluation.json').read_text(encoding='utf-8'))
if any(abs(actual[key] - ref[key]) > 0.1 for key in ref):
    raise ValueError("Les valeurs diffèrent de la référence fournie. Vérifier les versions et le fuseau horaire.")
