# LiteIME dictionary source

`frequency-english-50k.tsv` is a pinned, trimmed snapshot of the English 50k
frequency list from [Hermit Dave's FrequencyWords repository](https://github.com/hermitdave/FrequencyWords),
specifically `content/2018/en/en_50k.txt` at commit
`525f9b560de45753a5ea01069454e72e9aa541c6`.

The upstream repository licenses its code under MIT and its content under
**CC BY-SA 4.0**, and documents the 2018 lists as generated from OpenSubtitles
2018. Preserve this attribution and share any adapted frequency-list data
under the same terms. See the upstream repository and
[OpenSubtitles 2018](http://opus.nlpl.eu/OpenSubtitles2018.php) for provenance,
and [the CC BY-SA 4.0 license](https://creativecommons.org/licenses/by-sa/4.0/)
for the content terms.

Modifications made for LiteIME:

- retained the original frequency order and counts;
- retained only lowercase ASCII words matching `a-z` with optional internal
  apostrophes, and removed malformed/non-ASCII rows and duplicate normalized
  words (the current snapshot has no apostrophized entries);
- assigned compact retained ranks `1..46717` to the 46,717 retained entries;
- stored the result as `rank<TAB>word<TAB>count` with LF line endings so the
  Android build is reproducible and does not download anything.

`custom-seed.txt` is LiteIME-authored application vocabulary and is not part
of the third-party list.
