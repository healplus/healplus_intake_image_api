"""Build a Swagger test payload from a local JPEG without patient data."""

import argparse
import io
import json
from pathlib import Path

from PIL import Image, ImageCms, ImageOps

from build_payload import build_payload


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("photo", type=Path, help="Foto de teste sem dados de pacientes.")
    parser.add_argument("--output", type=Path, default=Path("payload-outra-foto.json"))
    args = parser.parse_args()
    if args.photo.resolve() == args.output.resolve():
        parser.error("Escolha um caminho de saída diferente do arquivo de entrada.")

    try:
        with Image.open(args.photo) as source:
            photo = ImageOps.exif_transpose(source)
            photo.thumbnail((2048, 2048), Image.Resampling.LANCZOS)
            source_profile = photo.info.get("icc_profile")
            if source_profile:
                photo = ImageCms.profileToProfile(
                    photo,
                    ImageCms.ImageCmsProfile(io.BytesIO(source_profile)),
                    ImageCms.createProfile("sRGB"),
                    outputMode="RGB",
                )
            else:
                photo = photo.convert("RGB")

            clean_photo = Image.new("RGB", photo.size)
            clean_photo.paste(photo)
    except (OSError, ValueError, ImageCms.PyCMSError) as error:
        parser.error(f"Não foi possível preparar a imagem: {error}")

    payload = build_payload(photo=clean_photo, jpeg_quality=90)
    args.output.write_text(json.dumps(payload, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"{args.output.resolve()} ({clean_photo.width} x {clean_photo.height} pixels)")


if __name__ == "__main__":
    main()
