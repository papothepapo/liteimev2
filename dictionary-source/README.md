# LiteIME dictionary source

`frequency-english-50k.tsv` is a pinned, trimmed snapshot of the English 50k
frequency list from [Hermit Dave's FrequencyWords repository](https://github.com/hermitdave/FrequencyWords),
specifically `content/2018/en/en_50k.txt` at commit
`525f9b560de45753a5ea01069454e72e9aa541c6`.

The upstream repository carries an MIT license for its project material and
documents the 2018 data as generated from OpenSubtitles 2018. Because the
word-frequency data is derived from that corpus, this snapshot is treated as
third-party **CC BY-SA 4.0** data: preserve this attribution and share any
adapted frequency-list data under the same terms. See the upstream repository
and [OpenSubtitles 2018](http://opus.nlpl.eu/OpenSubtitles2018.php) for
provenance, and [the CC BY-SA 4.0 license](https://creativecommons.org/licenses/by-sa/4.0/)
for the data terms.

Modifications made for LiteIME:

- retained the original frequency order and counts;
- retained only lowercase ASCII words matching `a-z` with optional internal
  apostrophes;
- removed duplicate normalized words and assigned a compact retained rank;
- stored the result as `rank<TAB>word<TAB>count` so the Android build is
  reproducible and does not download anything.

`custom-seed.txt` is LiteIME-authored application vocabulary and is not part
of the third-party list.

