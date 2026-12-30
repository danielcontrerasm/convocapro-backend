"""Genera un flujo para psql a partir del archivo privado de repaso."""
import json
from pathlib import Path
import sys


def field(text):
    if not isinstance(text, str) or not text.strip() or "\0" in text:
        raise ValueError("Campo vacío o incompatible")
    # COPY en formato text. Cada registro ocupa una sola línea física.
    return text.replace("\\", "\\\\").replace("\t", "\\t").replace("\r", "\\r").replace("\n", "\\n")


def records(source):
    data = json.loads(Path(source).read_text(encoding="utf-8"))
    if not isinstance(data, list) or not data:
        raise ValueError("Se necesita una lista de explicaciones")
    seen = set()
    for n, item in enumerate(data, 1):
        key = field(item["question"]), field(item["answer"])
        flag = item.get("reviewRecommended", False)
        if key in seen or not isinstance(flag, bool):
            raise ValueError(f"Par duplicado o indicador incorrecto en la entrada {n}")
        seen.add(key)
        yield "\t".join((*key, field(item["explanation"]), "t" if flag else "f"))


def main():
    if len(sys.argv) != 2 or sys.stdout.isatty():
        sys.exit("Canaliza la salida a psql e indica un archivo de entrada privado.")
    lines = list(records(sys.argv[1]))
    sys.stdout.reconfigure(encoding="utf-8")
    print(r"""\set ON_ERROR_STOP on
BEGIN;
SET LOCAL client_encoding = 'UTF8';
SET LOCAL lock_timeout = '5s';
CREATE TEMP TABLE incoming_notes (LIKE public.question_explanations) ON COMMIT DROP;
COPY incoming_notes (question_text, answer_text, explanation, review_recommended) FROM STDIN;""")
    print("\n".join(lines))
    print(r"""\.
LOCK TABLE public.question_explanations IN SHARE ROW EXCLUSIVE MODE;
DO $validate$
BEGIN
    IF EXISTS (
        SELECT FROM incoming_notes n WHERE NOT EXISTS (
            SELECT FROM public.questions q
            WHERE q.question_text = n.question_text
              AND n.answer_text = CASE upper(q.correct_answer)
                  WHEN 'A' THEN q.optiona WHEN 'B' THEN q.optionb
                  WHEN 'C' THEN q.optionc WHEN 'D' THEN q.optiond END
        )
    ) THEN
        RAISE EXCEPTION 'Hay explicaciones sin coincidencia exacta con el banco';
    END IF;
    IF EXISTS (
        SELECT FROM public.question_explanations
        GROUP BY question_text, answer_text HAVING count(*) > 1
    ) OR EXISTS (
        SELECT FROM incoming_notes n JOIN public.question_explanations old USING (question_text, answer_text)
        WHERE (n.explanation, n.review_recommended) IS DISTINCT FROM (old.explanation, old.review_recommended)
    ) THEN
        RAISE EXCEPTION 'Ya hay explicaciones duplicadas o distintas para el mismo par';
    END IF;
END
$validate$;
INSERT INTO public.question_explanations (question_text, answer_text, explanation, review_recommended)
SELECT question_text, answer_text, explanation, review_recommended FROM incoming_notes n
WHERE NOT EXISTS (SELECT FROM public.question_explanations old
                  WHERE old.question_text = n.question_text AND old.answer_text = n.answer_text);
COMMIT;""")


if __name__ == "__main__":
    main()
