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
| top inner | s | p | | v | |
| bottom outer | t | c | | j | q |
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

## Word history (reverse pinch)

Put two fingers close together on the keyboard and spread them apart:

* Spread on the **right half** → recent words, newest first.
* Spread on the **left half** → most used words, the most used at the bottom.
* The further you spread, the further you scroll (slightly accelerating). Lift a finger to type the highlighted word (plus a space; it replaces the word you were in the middle of). Bring the fingers back together to cancel.

History is stored only on the device, is not recorded in password fields or editors that ask for no personalised learning, and can be cleared from the app screen.

## Build (GitHub Actions only)

Push to `main` (or run the workflow manually). The APK appears as the `debug-apk` artifact in the Actions run. Tag `v*` builds a signed release (see `bash/utils-generate-keystore`).

## Install

1. Install the APK, open **QuantumKeyboard**.
2. **Enable keyboard** → switch QuantumKeyboard on.
3. **Select keyboard** → choose QuantumKeyboard.
4. Practice in the text field.

## Privacy

No `INTERNET` permission. Nothing you type leaves the device. The word history lives in the app private storage only.
