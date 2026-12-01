"""Build the Android offline place index from GeoNames cities500.zip."""

import argparse
from pathlib import Path
import struct
from zipfile import ZipFile


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("cities500_zip", type=Path)
    args = parser.parse_args()

    places = set()
    with ZipFile(args.cities500_zip) as archive, archive.open("cities500.txt") as records:
        for line in records:
            fields = line.decode("utf-8").rstrip("\r\n").split("\t")
            if fields[6] != "P" or fields[7] in {"PPLH", "PPLQ", "PPLW", "PPLX"}:
                continue
            name = fields[1].strip()
            if name:
                lat = round(float(fields[4]) * 100_000)
                lon = round(float(fields[5]) * 100_000)
                places.add((lat, lon, name))

    root = Path(__file__).resolve().parents[1]
    output = root / "app/src/main/assets/nearby-place-names.bin"
    with output.open("wb") as index:
        index.write(struct.pack(">I", len(places)))
        for lat, lon, name in sorted(places):
            encoded_name = name.encode("utf-8")
            index.write(struct.pack(">iiH", lat, lon, len(encoded_name)))
            index.write(encoded_name)


if __name__ == "__main__":
    main()
