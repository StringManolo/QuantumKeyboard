# QuantumKeyboard

An Android keyboard built around one idea: **one gesture = one character, and the gesture is a direction, not a position.**

No dictionary. No autocorrect. No themes. No settings. Just the shortest path between your thumbs and the text field.

## Why it should be fast

Typing speed on glass is limited by (a) how far a finger has to travel and how small the target is (Fitts' law), (b) how many gestures a character costs, and (c) whether both thumbs can work in parallel.

| Bottleneck | QuantumKeyboard |
|---|---|
| Aiming at small keys | 10 huge keys. You never aim: **direction** picks the character (tap + 4 flicks per key). |
| Waiting for the finger to lift | A flick commits the instant the thumb leaves the dead zone (18 dp). |
| Thumbs waiting for each other | Every finger is tracked independently; characters are emitted in **touch-down order**, so overlapping thumbs never reorder letters. |
| Same-hand letter pairs | The layout was optimised over English bigrams: vowels under the right thumb, consonants under the left, so most pairs alternate thumbs. |
| Latency | No prediction, no per-key blocking IPC: each character is one async `commitText()`. |

## Layout

Each key has 5 outputs: **tap** (big letter in the middle) and a **flick** left / up / right / down (small letters on that side).

| Left thumb (consonants) | tap | ← | ↑ | → | ↓ |
|---|---|---|---|---|---|
| top outer | r | f | x | m | w |
| top inner | s | p | list: recent | v | list: most used |
| bottom outer | t | c | PC keys layer | j | q |
| bottom inner | n | l | k | b | d |

| Right thumb (vowels) | tap | ← | ↑ | → | ↓ |
|---|---|---|---|---|---|
| top inner | i | / | " | y | & |
| top outer | o | u | z | + | g |
| bottom inner | e | ! | - | : | ; |
| bottom outer | a | ( | @ | ) | h |

| Center column | tap | ← | ↑ | → | ↓ |
|---|---|---|---|---|---|
| space (bottom) | space | , | enter | . | `123` / `abc` |
| top | backspace (hold = repeat) | delete word | shift | ' | ? |

Auto-capitalisation after `. ? !` and enter. Number/phone fields start on the `123` layer.

## Word lists

Flick **up on S** to open the list of **recent** words (newest first), flick **down on S** for the **most used** words. Drag to scroll (with momentum), tap a word to type it (plus a space; it replaces the word you were in the middle of). The list stays open until you pick a word or tap its header.

History is stored only on the device, is not recorded in password fields or editors that ask for no personalised learning, and can be cleared from the app screen.

## PC keys

Flick **up on T** to switch to the PC layer: arrows (flick on the bottom-inner right key), Ctrl / Alt / Shift, Tab, Shift+Tab, Esc, Ins, Del, Home, End, PgUp, PgDn and F1-F12. Tap `abc` (or flick down on space) to go back.

## Locking modifiers

* **Ctrl / Alt**: tap = armed for the next key only; **double tap = locked**; tap again = off. Ctrl, `abc`, `c` sends Ctrl+C; locked Ctrl keeps every letter a Ctrl shortcut until you unlock it.
* **Shift**: tap = next letter only (also counts as Shift for arrows / Tab); **double tap = caps lock**; tap again = off.
* Armed modifiers glow cyan, locked ones orange. Locks reset when you move to another text field.

## Swapping to the Hacker-style keyboard

**Drag sideways on the space key** (80 dp or more, either direction) to swap between the flick layout and a classic 5-row PC layout in the spirit of Hacker's Keyboard (letters, `?123` symbols, `Fn` page with F-keys, navigation and Ctrl chords; bottom row Ctrl, Alt, page key, space, arrows, Enter). The same drag on its space bar swaps back. A short flick on space still types `,` / `.` (those two are decided on release so they can't be confused with the swap drag).

## Build (GitHub Actions only)

Push to `main` (or run the workflow manually). The APK appears as the `debug-apk` artifact in the Actions run. Tag `v*` builds a signed release (see `bash/utils-generate-keystore`).

## Install

1. Install the APK, open **QuantumKeyboard**.
2. **Enable keyboard** → switch QuantumKeyboard on.
3. **Select keyboard** → choose QuantumKeyboard.
4. Practice in the text field.

## Privacy

No `INTERNET` permission. Nothing you type leaves the device. The word history lives in the app private storage only.
