#!/usr/bin/env python3
"""Generate Google Play Store graphics and screenshots from Tellypad's brand and snapshot assets."""

from pathlib import Path
from PIL import Image

REPO_ROOT = Path(__file__).resolve().parent.parent
RES_DIR = REPO_ROOT / "app" / "src" / "main" / "res"
SNAPSHOTS_DIR = REPO_ROOT / "app" / "src" / "test" / "snapshots" / "images"
GRAPHICS_DIR = REPO_ROOT / "app" / "src" / "main" / "play" / "listings" / "en-US" / "graphics"

ICON_SIZE = (512, 512)
ICON_MARK_MAX = 368
BANNER_SIZE = (1280, 720)
FEATURE_SIZE = (1024, 500)
TV_SIZE = (1920, 1080)
PHONE_SIZE = (1920, 1080)  # 16:9 landscape, within Play's [320..3840] and <= 2:1 rules

TV_SCREENSHOTS = [
    ("1-home.png", "home.png"),
    ("2-search-films.png", "search-films.png"),
    ("3-search-typing.png", "search-typing.png"),
    ("4-multi-region.png", "home-multi-region.png"),
    ("5-settings.png", "settings.png"),
]

PHONE_SCREENSHOTS = [
    ("1-home.png", "phone-home.png"),
    ("2-search-typing.png", "phone-search.png"),
    ("3-search-films.png", "search-films.png"),
    ("4-multi-region.png", "home-multi-region.png"),
    ("5-settings.png", "settings.png"),
]


def save_rgb_png(img: Image.Image, dest: Path) -> None:
    dest.parent.mkdir(parents=True, exist_ok=True)
    img.convert("RGB").save(dest, format="PNG", optimize=True)


def generate_icon(banner: Image.Image) -> None:
    """Extract the launchpad TV emblem from the left of tv_banner.png onto a 512x512 icon."""
    bg = banner.getpixel((0, 0))
    # Wordmark begins well to the right of x=530 on the 1280x720 banner.
    mark_limit_x = round(banner.width * 0.415)
    xs = []
    ys = []
    for y in range(banner.height):
        for x in range(mark_limit_x):
            pixel = banner.getpixel((x, y))
            if sum(abs(a - b) for a, b in zip(pixel, bg)) > 12:
                xs.append(x)
                ys.append(y)
    if not xs:
        raise RuntimeError("Could not locate Tellypad emblem in tv_banner.png")
    mark = banner.crop((min(xs), min(ys), max(xs) + 1, max(ys) + 1))
    scale = ICON_MARK_MAX / max(mark.width, mark.height)
    resized = mark.resize(
        (round(mark.width * scale), round(mark.height * scale)),
        Image.Resampling.LANCZOS,
    )
    canvas = Image.new("RGB", ICON_SIZE, bg)
    canvas.paste(
        resized,
        ((ICON_SIZE[0] - resized.width) // 2, (ICON_SIZE[1] - resized.height) // 2),
    )
    save_rgb_png(canvas, GRAPHICS_DIR / "icon" / "1.png")


def generate_banners(banner: Image.Image) -> None:
    tv_banner = banner if banner.size == BANNER_SIZE else banner.resize(BANNER_SIZE, Image.Resampling.LANCZOS)
    save_rgb_png(tv_banner, GRAPHICS_DIR / "tv-banner" / "1.png")

    # 1024x500 feature graphic: scale width to 1024 (1024x576), center-crop vertically to 500.
    scaled_w = FEATURE_SIZE[0]
    scaled_h = round(banner.height * (scaled_w / banner.width))
    scaled = banner.resize((scaled_w, scaled_h), Image.Resampling.LANCZOS)
    top = (scaled_h - FEATURE_SIZE[1]) // 2
    feature = scaled.crop((0, top, scaled_w, top + FEATURE_SIZE[1]))
    save_rgb_png(feature, GRAPHICS_DIR / "feature-graphic" / "1.png")


def fit_screenshot(src_name: str, dest: Path, target_size: tuple[int, int]) -> None:
    img = Image.open(SNAPSHOTS_DIR / src_name).convert("RGB")
    target_w, target_h = target_size
    if img.size == target_size:
        save_rgb_png(img, dest)
        return
    bg = img.getpixel((0, 0))
    scale = min(target_w / img.width, target_h / img.height)
    resized = img.resize(
        (round(img.width * scale), round(img.height * scale)),
        Image.Resampling.LANCZOS,
    )
    canvas = Image.new("RGB", target_size, bg)
    canvas.paste(
        resized,
        ((target_w - resized.width) // 2, (target_h - resized.height) // 2),
    )
    save_rgb_png(canvas, dest)


def main() -> None:
    banner = Image.open(RES_DIR / "drawable-xxxhdpi" / "tv_banner.png").convert("RGB")
    generate_icon(banner)
    generate_banners(banner)
    for out_name, src_name in TV_SCREENSHOTS:
        fit_screenshot(src_name, GRAPHICS_DIR / "tv-screenshots" / out_name, TV_SIZE)
    for out_name, src_name in PHONE_SCREENSHOTS:
        fit_screenshot(src_name, GRAPHICS_DIR / "phone-screenshots" / out_name, PHONE_SIZE)
    print(f"Generated Play Store assets in {GRAPHICS_DIR.relative_to(REPO_ROOT)}")


if __name__ == "__main__":
    main()
