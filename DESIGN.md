# WII-UU design

How WII-UU looks, and why. Read this before you add a screen, a page or a button.

The menu, the settings and the setup guide are the reference. If something new doesn't look like it
came from the same console as those three, change the new thing.

## The idea

WII-UU should feel like a console you own: bright, soft, a little playful, and quick to answer. It is
not a desktop program that happens to run full screen.

1. **It's a TV first.** People sit three metres away with a controller. Text is large, there are few
   things on screen, and it is always obvious what is chosen.
2. **One family.** Every screen shares a background, a card, a button and a cursor. A new feature
   borrows them; it doesn't bring its own.
3. **Things sit on top of each other.** Background, then card, then control. Soft shadows show the
   layers, so boxes don't need borders.
4. **One blue.** The accent means "you are here" or "this is the main thing to do". If everything is
   blue, nothing is chosen.
5. **The player picks the colours.** Light, dark and theme files must all work, on every screen.
6. **Charm lives in the details.** The mascot, the ring, the pouring milk. It never makes anyone wait,
   and it never covers what they're reading.

## Colours

Never write a colour into a screen. Ask for its role, and themes keep working.

| Role | Light | Dark | Used for |
|---|---|---|---|
| `background-top` / `-bottom` | `#F7F8FA` / `#E2E6EA` | `#1C2025` / `#0F1113` | The page, top to bottom |
| `card` | `#FFFFFF` | `#262B31` | Cards, dialogs, pills on the background |
| `button` | `#EEF0F2` | `#343A42` | Buttons and wells on a card |
| `text` | `#3C4043` | `#E6E9EC` | Titles, labels, values |
| `text-dim` | `#8A9099` | `#9AA3AD` | Hints and second lines, never the only copy of something important |
| `accent` | `#00A8E8` | `#26B9F2` | The cursor, the main action, the "UU" |

The full list is in [`MenuPalette`](engine/src/wiiuu/ui/MenuPalette.java). In the menu, use
`MenuView.ACCENT`, `TEXT`, `TEXT_DIM`, `CARD` and `button()`. In Swing windows, use `UiTheme.colour(...)`.
On the website, use the CSS variables.

Two things may bring their own colour: **console tiles**, which carry their console's colour, and
**user avatars**, which borrow from the same set. That is where the menu gets its variety, so the rest stays quiet.

### The sister apps

Each app has one flavour and keeps everything else: the same layout, shapes and spacing.

| App | Flavour | Main colours |
|---|---|---|
| WII-UU | Clean white and blue | `#00A8E8` on `#F7F8FA` |
| Choccy Milk | Cocoa (dark) and Milk (light) | `#6B3E26`, `#D7A27A` |
| CrossMatcha | Matcha | `#B8D77B` on `#14251B` |

## Shapes

- **Background:** the gradient with faint pinstripes and two soft blooms. `MenuView.paintBackdrop` in the
  menu, `Ui.page` in Swing windows. Never a flat fill.
- **Cards:** round corners, a soft shadow, no border, no coloured stripe. A card is as tall as what's in it.
  Don't stretch one to fill the screen.
- **Buttons are pills.** The corner radius is the full height. On the background they are `card` with a
  shadow; on a card they are `button` without one. A button the same colour as what it sits on is a bug.
- **The cursor:** an accent ring just outside the chosen tile or card, with a small gap. Chosen buttons may
  fill with the accent instead. Colour alone isn't enough: the shape has to change too.
- **Dialogs** dim the screen behind them and sit in the middle.

## Text

- Nunito first, then the system's own rounded or plain sans. Use `MenuView.font` or `UiTheme.font`, never
  `new Font(...)`.
- Two weights: bold for titles, labels and buttons; plain for the rest.
- Sizes follow the window's height, so a 4K TV and a small handheld show the same picture. No fixed pixel sizes.
- Long names end in "…". Text never runs over its neighbour. If a hint doesn't fit, leave it out or move it.

Words are short and friendly, in sentence case. Buttons say what happens: "Sign Out & Quit", not "OK". Errors
say what to do next. An empty screen says why it's empty and how to fill it.

## Moving around

- Everything works with a D-pad, A and B. The mouse, keyboard and phone are equal, not extra.
- B always goes back. There is no screen you can get stuck in.
- Stay inside WII-UU: no operating system dialogs. Text is typed on the on-screen keyboard.
- The buttons' line sits at the bottom, small and dim, always in the same style: `A: Select   B: Back`.

## Motion

- Short and soft: about 200–300 ms for menus and pages, up to half a second for the setup guide.
- Movement explains something: where a page came from, which tile was chosen.
- Any input skips an intro. The website respects "reduce motion".
- It has to stay smooth on a Raspberry Pi. Draw expensive things once and keep the picture.

## The website

The site is the menu as a web page: the same pinstripes, pills and white cards.

- The front page, Choccy Milk's page and CrossMatcha's page share one layout. Support pages share
  [`support.css`](docs/support/support.css) and `support.js`.
- Screenshots wear the menu's blue cursor: a 4px accent outline, 5px away.
- Light and dark both work, follow the system, and can be switched with ◐. The choice carries across the
  front page, the app pages and the support pages.
- Check it at 390px wide. Only code blocks and wide tables may scroll sideways, inside their own box.
- One main button per section. The rest are quiet.

## Before you call it done

- [ ] Light, dark and one theme file (try `gameboy`)
- [ ] 1280×720, 1920×1080, and a small window
- [ ] Controller only, start to finish
- [ ] The longest name you can think of, an empty list, and more than one page
- [ ] Next to the home menu: does it look like the same console?

Many screens can be drawn without a window, which makes checking quick:

```bash
java -jar build/wiiuu.jar --snapshot menu.png --snapshot-view home
```

`home`, `games`, `pad`, `power` and `playing` are the views. The tests in `test/wiiuu/ui` draw others into `build/`.
