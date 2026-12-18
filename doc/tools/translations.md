# Translations

The game can be played in English, French, German, Spanish, Italian and
Russian, picked in the options window (Options, then Language), or with
`XFTL_LANG` (see [parameters.md](parameters.md)). This is where its text
is, how to translate it, and how to check a translation.

## Where the text is

The game's text comes in two layers, so anything a language hasn't got yet
is shown in English (see `Translator`):

| Text | English | Translations |
|---|---|---|
| Vanilla FTL's | `data/text_*.xml` in `ftl.dat` | `data/text-<lang>.xml` in `ftl.dat`, already done |
| XFTL's own (the menus, windows and messages it adds) | `src/main/resources/assets/lang/en.xml` | `src/main/resources/assets/lang/<lang>.xml` |

Each string is a `<text>` with the same `name` as the English one:

```xml
<text name="xftl_button_back">RETOUR</text>
```

The strings shown before the game has found `ftl.dat`
(`xftl_select_datafile_*` and `xftl_screen_small_*`) stay in English: they're
drawn in a font with only English letters.

## The rules

- Keep the placeholders `\1`, `\2` and `\3`: the game puts a number or a
  name there. They can move within the sentence.
- `\n` is a line break. The short texts with them (the confirmation boxes,
  the warnings) are laid out by hand, so keep theirs.
- Escape `&` as `&amp;`, `<` as `&lt;` and `>` as `&gt;`. Quotes and
  apostrophes are fine as they are.
- FTL's fonts (`fonts/*.font` in `ftl.dat`) have ASCII, the Latin letters
  with accents and the Cyrillic alphabet, « », „ and ”, but not “, ‘ ’ (the
  typographic apostrophe), – —, or …: use `"`, `'`, `-` and `...`. The
  check below lists anything they can't draw.
- Buttons and titles have a fixed size: keep them about as long as the
  English. Ones in capitals are in capitals in the game.
- Use vanilla's own translation's words (its `text-<lang>.xml`) for the
  systems, races, resources and so on, and the same word for the same thing
  everywhere.

## Checking a translation

```sh
python3 tools/check_translations.py           # every language
python3 tools/check_translations.py fr        # one
python3 tools/check_translations.py fr --list # and the names of the missing strings
python3 tools/check_translations.py fr --todo # the missing strings, in English, to start from
python3 tools/check_translations.py --strict  # missing strings are errors too
```

For each language it says how many strings are translated, and lists as
errors: translations of strings that aren't in English (a typo in the name,
or a string that's gone), placeholders that aren't the English's, characters
the fonts can't draw (from `ftl.dat`: `--dat`, `XFTL_DATAFILE` or
`./ftl.dat`), empty translations, ones given twice, and files that aren't
valid XML; and as warnings, line breaks that aren't the English's. It exits
with 1 if there are errors.

`--todo` prints every missing string as it is in English, under a comment
naming the file it goes in: translate them in place and paste them into the
file.

## Writing new text

Add the English string to `src/main/resources/assets/lang/en.xml` and use
its key in the game. It then shows up as missing in each language's check.

## Adding a language

1. Add it to `Language` (its code, and its name in itself), and to
   `LANGUAGES` in `tools/check_translations.py`.
2. Copy `assets/lang/fr.xml` to the new code, with the header changed and
   no strings.
3. Check that the fonts have its letters (`check_translations.py` lists any
   they haven't).
