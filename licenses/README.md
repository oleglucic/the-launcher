# Third-party assets bundled in setl

| Asset | Source | License |
|---|---|---|
| Instrument Sans (variable, wght 400–700, width pinned to 100) | github.com/google/fonts `ofl/instrumentsans` | SIL OFL 1.1, see `InstrumentSans-OFL.txt` |
| Instrument Sans Italic (weight 500, width 100), for subtitles | the same | the same |

Fonts are subset to Latin, Latin-1 and Latin Extended-A (Serbian č ć ž š đ) plus common punctuation, with fontTools (`pyftsubset`, all layout features kept). Files: `app/src/thelauncher/res/font/`.
