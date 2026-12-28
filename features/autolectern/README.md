# autolectern: Auto Lectern

Cycles a librarian's trades until it offers the book you want. Turn it on while looking at the
lectern: the client breaks it, places it back from your main hand, waits for the villager to
re-employ and reads the new trades, round after round. When a book inside your price and level
bounds shows up, the cycle stops and the chat says so.

Hold a lectern in your main hand to start: the cycle places it back each round. Stand close enough
to trade with the villager. What the client does is the game's own digging, placing and trading:
no packet the game wouldn't send.

| Setting | Kind | Default |
| --- | --- | --- |
| Book wanted | choice | Any |
| Level, 0 is any | 0-5 | 0 |
| Max emeralds | 1-64 | 40 |
| Ticks between rounds | 20-600 | 100 |

```sh
./gradlew :features:autolectern:check
```
