# MedSilo privacy policy

MedSilo is an Android app that keeps family medical records on your phone. This page says what it does with your data. It matches what the code does and what [data handling](data-handling.md) describes.

## Short version

- MedSilo has no network access. It cannot send anything over the internet, and it has no account, server, analytics or crash reporting.
- Your records stay on your phone, encrypted.
- Nothing leaves the phone unless you add an appointment to a calendar or share an appointment file. MedSilo shows you the exact text first.

## What MedSilo stores

Only what you add or import, for each person you set up:

- records such as exams, consultations, vaccines, and the files you attach;
- lab values read from an attachment, after you confirm them;
- glucose, blood pressure and weight readings, entered by hand, imported from a CSV file, or imported from Health Connect after you confirm the preview;
- the PIN and recovery settings that protect the app;
- if you set up medication reminders, a small encrypted reminder list on the phone with each person's times of day, days of the week and refill dates. It holds no medicine names or doses.

## How it is protected

- Each person has one encrypted database. Attachments are encrypted files. Files and keys are named by a random code, never by a name; the names you give people are kept encrypted (not stored in clear from version 0.5.1). Versions 0.5.0 and earlier kept the names in a plain file; if you install a newer version over them, the app refuses to open that data, leaves the file as it is and shows an explanation, and the file stays until you uninstall MedSilo.
- The keys are protected by your PIN and by your recovery code. If you turn on fingerprint or face unlock, a key held in the Android Keystore protects them too.
- The app locks after a short time away and wipes the open keys from memory when it locks.
- Screens that show health data block screenshots and screen recording.
- Backups to Google or to another device are turned off, so the data is not copied by Android's backup.

## Notifications and reminders

- Medication reminders are optional and per medicine. On the lock screen they say only "Reminder due", with no name of a person or medicine; names appear after you unlock.
- Notifications are marked local only, so Android does not bridge them to other devices.
- To arrive on time MedSilo asks for Android's exact-alarm permission. Without it a reminder can arrive up to about an hour late.
- Another app that you allow to read notifications can see the generic text and press the Taken, Skip or Snooze buttons on a reminder that was shown.
- Deleting a person removes their reminders and any notification already shown.

## Health Connect

- MedSilo can read blood glucose, blood pressure and weight from Health Connect on Android 14 and later. It only reads. It never writes to Health Connect.
- You allow one type at a time. You can take the access back at any time in Health Connect.
- Readings are copied into MedSilo only after you see a preview and confirm. Later changes or deletions in Health Connect are not mirrored, and imported readings stay until you delete them.
- MedSilo does not keep which app a reading came from.

## Files you pick

- When you add an attachment, MedSilo stores an encrypted copy and the file's name, inside the encrypted database. It does not keep where the file came from.
- When you pick a CSV file to import, MedSilo reads it once and keeps neither the file nor its name.

## Text recognition

- Reading lab values from a photo or PDF uses Google's ML Kit text recognition, which runs on the phone. The image and the text never leave it.
- ML Kit includes a component that collects usage metrics such as timings. Without network access it cannot send them, and on our tests its local queue stays empty.

## Appointments and calendars

An appointment is stored in that person's encrypted database like any other record. It leaves MedSilo only when you ask, in one of three ways, and each time MedSilo shows the exact text first and waits for you to continue.

- **What the text holds.** By default only "Appointment" and the time, marked private and busy. The reason, the provider, the place, the preparation notes or a title you type are added only if you switch them on for that appointment. MedSilo never adds anyone's name.
- **Open in your calendar app.** MedSilo asks your calendar app to add the event. It needs no permission, and you save the event there. MedSilo cannot see whether you saved it, or change or remove it later.
- **Keep calendar events up to date (optional, per person).** If you turn this on, Android asks for permission to read and write your calendar. MedSilo then adds, changes and removes its own events in a calendar you pick. It looks only for its own events and the list of calendars you can fully manage on this phone, including a calendar someone shared with you with full rights. **If you pick a shared calendar, the people it is shared with can see the events MedSilo writes there.** **When MedSilo keeps events up to date, Android notes on each event that MedSilo created it, and other apps that can read your calendar may see that.** Turning it off stops MedSilo using the calendar at once; the permission itself stays in Android settings until you remove it, and it is shared by everyone in MedSilo.
- **A calendar file (`.ics`).** MedSilo writes one event to a temporary file and offers it to the app you choose. The file has no reminder. A copy is not encrypted, MedSilo cannot delete it once sent, and the receiving app can see that MedSilo sent it. MedSilo deletes its own temporary file 15 minutes after it is made, or at the next start if MedSilo was closed, and always when the records are locked or another person is opened.
- **Calendar accounts sync online.** If the calendar belongs to an online account, the event, including any text you shared, is stored there and shared with the people that calendar is shared with.
- **Uninstalling does not remove events.** Events stay in your calendar. Remove them first with "Remove all calendar events", or delete them in your calendar app.

## Network use by other apps

The privacy-policy link in MedSilo opens this page in your browser. That is your browser's network access, not MedSilo's.

## Deleting your data

- Delete a record, a reading or an import in the app, or delete a person to remove all of that person's data. Deleting a person also removes the calendar events MedSilo keeps up to date for them, as far as it can, and tells you how many it could not remove. Events you opened in your calendar app, and files you shared, stay where they are; remove them there.
- Uninstalling MedSilo, or clearing its storage in Android settings, removes everything it stored.

## Changes and contact

If this policy changes, the new text replaces this page and the date below changes. Questions and reports go to the [issue tracker](https://github.com/pirlruc/medsilo/issues). Do not put health data in an issue.

Last updated: 2026-12-16.
