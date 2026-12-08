# Translating Kumquat

Thank you for helping! You only edit one text file; no coding, no tools needed.

Polish, Simplified and Traditional Chinese, Spanish, Brazilian Portuguese and Russian are already in, as **machine translations
(MTL by halasik3, not proof-read)** — Kumquat says so in Settings → Language. Fixing one is as welcome as a new language: edit that
language's file (step 2 on), and once you've gone through it, empty `language_note` so the note goes away.

## How

1. **New language: copy** [`app/src/main/res/values/strings.xml`](app/src/main/res/values/strings.xml) (English) into a new folder for your language:

   | Language | Folder |
   |---|---|
   | Simplified Chinese | `app/src/main/res/values-zh-rCN/strings.xml` |
   | Traditional Chinese | `app/src/main/res/values-zh-rTW/strings.xml` |
   | Polish | `app/src/main/res/values-pl/strings.xml` |
   | Spanish | `app/src/main/res/values-es/strings.xml` |
   | others | `values-<language code>` (e.g. `values-de`, `values-fr`, `values-pt-rBR`) |

2. **Translate the text between the tags**, not the names:

   ```xml
   <string name="history_saved_1_s">Saved %1$s</string>          <!-- English -->
   <string name="history_saved_1_s">已节省 %1$s</string>           <!-- Simplified Chinese -->
   ```

3. **Check it in the app:** in Kumquat, **Settings → Language → Try a translation file**, and pick your file. Kumquat shows itself
   with your text straight away (anything not translated stays English). Edit, then **Load it again** to see changes; **Stop**
   goes back to Kumquat's own text.

4. **Send it in** — either open a pull request, or attach the file to a new issue (or to the language's issue, e.g. #2 for Simplified
   Chinese). Partial translations are fine: anything not translated shows in English.

Kumquat follows the phone's language, or pick one in Kumquat: **Settings → Language** (it lists only the languages Kumquat has).

## Rules

- **Placeholders stay:** `%1$s`, `%2$s`, `%1$d` are filled in by the app (a size, a name, a count). Keep each one exactly once; you may
  move them (`%2$s … %1$s`) to fit your grammar.
- **Plurals:** `<plurals>` have one line per form. Fill in the forms your language uses — Chinese only needs `other`; Polish uses
  `one`, `few`, `many`, `other`.
- **Escapes:** write `\'` for an apostrophe and `\"` for a quote; `\n` is a new line. Leave `&amp;`, `&lt;` as they are.
- **Don't translate:** `.nup`, `.nsz`, `.nsp`, `.xci`, `.xcz`, `prod.keys`, `title.keys`, Peanuts Native, Banana Native, Eden, Kumquat,
  and folder names like `Android/data`.
- **Context:** the comment above each text says where it appears, what kind of text it is and what each placeholder holds, e.g.
  `<!-- where: Library · filter chip, keep it short · %1$s = a number -->`. Comments don't need translating — you can leave them out.
- **Keep it short:** buttons and tabs have little room — on a phone a long word may be cut off.

## Not translated

Job logs (Queue → Repacks → a job's Log) stay in English, so bug reports can be read by the developer. The README and the reference guide are
English for now.

## After you send it

Your translation comes with the next version of Kumquat.
