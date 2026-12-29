# Kilometrina 1.1.12: simpler expense entry

- A trip without expenses opens directly on the entry form with the numeric keyboard; otherwise the list opens first.
- A receipt can be photographed or picked before the expense is saved. If only the receipt fails, the expense stays saved and a retry updates the same entry.
- Recurring amounts are offered as one-tap suggestions. "Shrani in dodaj še enega" keeps the form open and the selected kind for consecutive tolls.
- The list shows one tappable row per expense; editing and deletion are in the form.
- The trip editor shows the expense total with a button to the expenses instead of two read-only fields.
- The expense window stays on top of the trip editor after a rotation or a return from the camera.

Room/backup schema remains 7. Version code is 122.

## Validation on 27 December 2026

65 unit tests and 19 instrumentation tests covering expenses, trip editing and the workflow passed on an Android 15 emulator. Attaching a PDF receipt, including across an activity recreation, was completed by hand on the emulator. Camera capture was tested with a simulated camera only.

Not covered: live GPS tracking, a real camera and a physical phone.

The APK is signed with the release certificate introduced in 1.1.7. The signed 1.1.11 package was updated in place on the emulator with synthetic data; trips, saved places and attachments remained available, and an expense with a PDF receipt was added in the signed build.
