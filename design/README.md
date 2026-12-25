# The design package

- [`prototype/index.html`](prototype/index.html): the redesign to click through, in one file. Download it and open it in a browser. Type on it, hold the space bar, slide on delete, open the Crescent app and touch a part of the keyboard, fold and unfold the phone, change the look.
- [`logos/`](logos): three marks ([side by side](logos/compare.svg)), each as `-icon`, `-glyph` (one colour), `-adaptive-background`, `-adaptive-foreground` and `-adaptive-safe-zone`.
- `logos.py`, `icons.py`, `build_prototype.py`: what makes them. The launcher icon and the app's icons come from the same scripts, and the prototype's colours are read from the app's `Palette.kt`, so nothing here can drift from the app.

```
python3 design/logos.py --android app/src/main/res/drawable
python3 design/icons.py app/src/main/res/drawable
python3 design/build_prototype.py
```

Why it looks and works the way it does: [`docs/redesign/DESIGN.md`](../docs/redesign/DESIGN.md).
