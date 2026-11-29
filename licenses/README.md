# Third-party assets bundled in The Launcher

| Asset | Source | License |
|---|---|---|
| Instrument Sans (variable, wght 400–700, width pinned to 100) | github.com/google/fonts `ofl/instrumentsans` | SIL OFL 1.1, see `InstrumentSans-OFL.txt` |
| Instrument Serif Regular + Italic | github.com/google/fonts `ofl/instrumentserif` | SIL OFL 1.1, see `InstrumentSerif-OFL.txt` |

Fonts are subset to Latin, Latin-1 and Latin Extended-A (Serbian č ć ž š đ) plus common punctuation, with fontTools (`pyftsubset`, all layout features kept). Files: `app/src/thelauncher/res/font/`.
