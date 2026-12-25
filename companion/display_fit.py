"""Fit decoded RGB in the visible desktop area, without crop or media files."""
import math
import re

from h264_decoder import MAX_SIDE, MAX_PIXELS, _load_av

# Do not let a huge window allocate unbounded scaled images. Keep the aspect.
DISPLAY_SIDE = 2560
DISPLAY_PIXELS = 2560 * 1440
_HEADER = re.compile(rb"\AP6\n([1-9][0-9]{0,3}) ([1-9][0-9]{0,3})\n255\n")


def fit_size(width, height, box_width, box_height):
    if not 1 <= width <= MAX_SIDE or not 1 <= height <= MAX_SIDE or width * height > MAX_PIXELS:
        raise ValueError("dimensão RGB inválida")
    if box_width < 1 or box_height < 1:
        return None
    factor = min(box_width / width, box_height / height,
                 DISPLAY_SIDE / width, DISPLAY_SIDE / height,
                 math.sqrt(DISPLAY_PIXELS / (width * height)))
    return max(1, int(width * factor)), max(1, int(height * factor))


def ppm_size(data):
    match = _HEADER.match(data)
    if match is None:
        raise ValueError("PPM inválido")
    width, height = map(int, match.groups())
    if not 1 <= width <= MAX_SIDE or not 1 <= height <= MAX_SIDE or width * height > MAX_PIXELS:
        raise ValueError("dimensão RGB inválida")
    if len(data) != match.end() + width * height * 3:
        raise ValueError("PPM incompleto")
    return width, height, match.end()


def scale_ppm(data, box_width, box_height, av=None):
    """Return fitted RGB PPM, using native FFmpeg scaling from the pinned wheel."""
    width, height, offset = ppm_size(data)
    target = fit_size(width, height, box_width, box_height)
    if target is None:
        return None
    w, h = target
    if (w, h) == (width, height):
        return data
    av = av if av is not None else _load_av()
    source = av.VideoFrame(width, height, "rgb24")
    plane = source.planes[0]
    row = width * 3
    stride = plane.line_size
    if stride < row or plane.buffer_size < stride * height:
        raise ValueError("buffer RGB inválido")
    if stride == row and plane.buffer_size == row * height:
        plane.update(memoryview(data)[offset:])
    else:
        buffer = bytearray(plane.buffer_size)
        pixels = memoryview(data)[offset:]
        for y in range(height):
            buffer[y*stride:y*stride+row] = pixels[y*row:(y+1)*row]
        plane.update(buffer)
    result = source.reformat(width=w, height=h, format="rgb24", interpolation="FAST_BILINEAR")
    plane = result.planes[0]
    stride = plane.line_size
    row = w*3
    if stride < row or plane.buffer_size < stride*h:
        raise ValueError("buffer escalado inválido")
    raw = bytes(plane)
    pixels = raw if stride == row and len(raw) == row*h else b"".join(raw[y*stride:y*stride+row] for y in range(h))
    return f"P6\n{w} {h}\n255\n".encode("ascii") + pixels
