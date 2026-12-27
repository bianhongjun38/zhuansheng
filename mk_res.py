"""Generate the Android launcher icon at each supported display density."""

from pathlib import Path

from PIL import Image, ImageDraw


ROOT = Path(__file__).resolve().parent / "res"
DENSITIES = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}
BACKGROUND = "#0B161B"
BORDER = "#29434B"
MOUNTAIN = "#234440"
FOREGROUND = "#76E4C4"
SUN = "#FFB57B"


def make_icon(size):
    scale = size * 4 / 48
    width = size * 4
    image = Image.new("RGBA", (width, width))
    draw = ImageDraw.Draw(image)

    def points(*coords):
        return tuple(round(coord * scale) for coord in coords)

    draw.rounded_rectangle(points(1, 1, 47, 47), radius=round(11 * scale),
                           fill=BACKGROUND, outline=BORDER, width=round(1.5 * scale))
    draw.ellipse(points(31.5, 9.5, 39, 17), fill=SUN)
    draw.polygon(points(6.5, 34, 18.2, 16.4, 26.3, 27, 31, 22.3, 41.5, 34, 41.5, 38, 6.5, 38),
                 fill=MOUNTAIN)
    draw.line(points(7, 34, 18.2, 16.4, 26.3, 27, 31, 22.3, 41, 34), fill=FOREGROUND,
              width=round(2.2 * scale), joint="curve")
    draw.line(points(16, 41, 19.5, 38, 26.1, 36.6, 27.9, 35, 26.2, 33.3, 26.7, 31.7),
              fill=SUN, width=round(1.4 * scale), joint="curve")
    return image.resize((size, size), Image.Resampling.LANCZOS)


def main():
    for density, size in DENSITIES.items():
        folder = ROOT / f"drawable-{density}"
        folder.mkdir(parents=True, exist_ok=True)
        make_icon(size).save(folder / "ic_launcher.png", optimize=True)


if __name__ == "__main__":
    main()
