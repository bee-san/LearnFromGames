# VOCR runtime

The recogniser and full-frame text spotter from
[bee-san/vita-vn-ocr](https://github.com/bee-san/vita-vn-ocr), copied unchanged
from `runtime/` at commit `6ece63ca0c5f900e2d6711578f9cf61ad214c7ec`. Plain
C99, no allocation. GPL-3.0-or-later (`LICENSE`).

LearnFromGames runs it on every picture of the game as the cheap first pass
that says what text is on screen (`app/src/main/cpp/lfg_vocr.c`).

The weights are not here. They are for non-commercial use only: see the
attribution files beside them in `app/src/main/assets/vocr/`.
