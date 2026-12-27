# Kilometrina 1.1.11: safer data transfer and a shorter daily workflow

## Corrections

- Backups are written and read as a stream, so an export with large attachments can always be imported again.
- Restore shows a preview, keeps one safety copy of the previous state and offers an undo. The copy lives in the app's private storage and disappears when the app is uninstalled.
- An active trip and a restore exclude each other, so a restore can no longer delete a trip that has just started.
- A rejected GPS jump is no longer used as the trip endpoint.
- A duplicated built-in Prodent place and vehicle names over 80 characters no longer make a backup fail.
- House numbers are kept in address labels, and a postal code is not mistaken for a house number.
- A clock correction during a trip can no longer save an end time before the start time.
- A slow load of one trip can no longer replace the route shown for another trip.

## Interface

- Home: the start button is visible without scrolling, the vehicle can be switched in place, the route review is an inline card instead of a blocking dialog, and a monthly summary was added.
- Trips: compact cards with a menu for less frequent actions, a direct expense button and a confirmation before unsaved edits are discarded.
- Reports: the monthly report and submission package come first; the selected month is shared with Trips.
- Typed text and scroll position survive tab changes. Decimal values in the trip editor use a comma, invalid values are named next to the save button, and location suggestions stay visible above the keyboard. Navigation labels stay on one line with a large system font.

Room/backup schema remains 7. Version code is 121. The new runtime dependency is `jackson-core` 2.18.6.

## Validation on 27 December 2026

64 unit tests passed. All 26 instrumentation tests passed on an Android 15 emulator, including the private-backup round trip supplied through `backupFixture`; after the final trip-form change the eight trip-form and workflow tests were run again, including one new test. Release lint reported zero errors. Backup export, restore, undo and the monthly ZIP worked in a minified build. Manual trip entry with an expense was completed on the emulator.

APK and AAB are signed with the release certificate introduced in 1.1.7. The published 1.1.10 package was updated in place to the signed 1.1.11 package on the emulator with synthetic data; trips, saved places and attachments remained available.

Not covered: live GPS tracking (the emulator has no Google Play services) and a physical phone.
