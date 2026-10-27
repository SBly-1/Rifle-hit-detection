"""Проверить окружение и базовые операции OpenCV без внешних фотографий."""

import platform
import sys


def main() -> int:
    if sys.prefix == sys.base_prefix:
        print("Активируйте окружение: source .venv/bin/activate", file=sys.stderr)
        return 1

    try:
        import cv2
        import numpy as np
    except ImportError as error:
        print(f"Не удалось импортировать зависимости: {error}", file=sys.stderr)
        print("Установите их: python -m pip install -r requirements.txt", file=sys.stderr)
        return 1

    print(f"Python: {platform.python_version()}")
    print(f"Интерпретатор: {sys.executable}")
    print(f"OpenCV: {cv2.__version__}")
    print(f"NumPy: {np.__version__}")

    image = np.full((128, 128, 3), 255, dtype=np.uint8)
    cv2.circle(image, (64, 64), 12, (0, 0, 0), thickness=-1)
    success, encoded = cv2.imencode(".png", image)
    if not success:
        raise RuntimeError("OpenCV не смог закодировать изображение в PNG")

    decoded = cv2.imdecode(encoded, cv2.IMREAD_COLOR)
    if decoded is None or not np.array_equal(image, decoded):
        raise RuntimeError("Изображение изменилось после кодирования и чтения PNG")

    gray = cv2.cvtColor(decoded, cv2.COLOR_BGR2GRAY)
    _, binary = cv2.threshold(gray, 127, 255, cv2.THRESH_BINARY_INV)
    contours, _ = cv2.findContours(binary, cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_SIMPLE)
    if len(contours) != 1:
        raise RuntimeError(f"Ожидался один контур, найдено: {len(contours)}")

    print("OK: создание изображения, PNG, перевод в серый, порог и поиск контура работают.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
