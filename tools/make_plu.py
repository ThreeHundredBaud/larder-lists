#!/usr/bin/env python3
"""Builds android/app/src/main/assets/plu.tsv from the IFPS PLU code list.

Export the list from https://www.ifpsglobal.com/plu-codes (Search with no filters, then export to
Excel), then run:  python3 tools/make_plu.py commodities.xlsx

Each line is: code <tab> name <tab> variety/size <tab> category <tab> 1 if retailer assigned.
The name is the commodity in plain words ("Bananas"), so a scan ticks "Bananas" on a list, and the
variety and size ("Yellow (includes Cavendish)") become the item's note.
"""
import re
import sys

import openpyxl

OUT = "android/app/src/main/assets/plu.tsv"

# Commodities that are only a group: the store decides what the code means.
NO_NAME = {"FOR USE WITH ALL COMMODITIES", "OTHER FRUITS", "OTHER VEGETABLES", "OTHER HERBS", "OTHER NUTS"}


def clean(text):
    return re.sub(r"\s+", " ", str(text or "")).strip()


def commodity_name(commodity):
    """'PEPPERS (CAPSICUMS)' -> 'Peppers', 'ARUGULA/ROCKET' -> 'Arugula', 'BOK CHOY (PAK CHOI)' -> 'Bok choy'."""
    c = clean(commodity)
    if c.upper() in NO_NAME:
        return ""
    c = re.sub(r"\s*\(.*?\)", "", c)
    c = re.split(r"[/,]", c)[0].strip()
    return c[:1].upper() + c[1:].lower()


def main(path):
    wb = openpyxl.load_workbook(path, read_only=True)
    rows = list(wb.worksheets[0].iter_rows(values_only=True))
    header = rows[0]
    seen = {}
    for raw in rows[1:]:
        r = dict(zip(header, raw))
        if r.get("Plu") is None or r.get("Deleted_at") or clean(r.get("Status")) not in ("Approved", ""):
            continue
        code = str(int(r["Plu"]))
        if code in seen:
            continue  # listed again with a growing-region note: same product
        variety = clean(r.get("Variety"))
        retailer = variety.lower() == "retailer assigned"
        size = clean(r.get("Size"))
        detail = "" if retailer else ", ".join(x for x in [variety, "" if size.lower() == "all sizes" else size.lower()] if x)
        name = commodity_name(r.get("Commodity"))
        seen[code] = "\t".join([code, name, detail.replace("\t", " "), clean(r.get("Category")), "1" if retailer else "0"])
    with open(OUT, "w", encoding="utf-8") as f:
        f.write("# IFPS PLU codes (ifpsglobal.com): code, name, variety/size, category, retailer assigned\n")
        for code in sorted(seen, key=int):
            f.write(seen[code] + "\n")
    print(f"Wrote {len(seen)} codes to {OUT}")


if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else "commodities.xlsx")
