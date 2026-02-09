# notes_me

A fresh Android Jetpack Compose app that will grow into a lightweight workspace for notes, documents, and prompt chat. This repo currently ships with:

- A single-activity Compose UI that lets users add notes with titles, content, categories, and folders.
- Inline editing plus delete, archive, star, and pin actions for quick organization.
- List and grid view toggles with a simple note thumbnail preview.
- Delete confirmations with undo via snackbar, plus folder management dialogs.
- Document preview rows open in external viewers and bulk note actions support move/archive/delete.
- A document pick-and-list section backed by Android file pickers, with metadata persisted in Room.
- A chat-style prompt bar at the bottom to capture quick interactions.

## Setup

Android Studio is already installed on this machine, so follow these steps to open and run the app:

1. Open `notes_me` as a project in Android Studio. The IDE will download the Gradle distribution referenced by the wrapper and set up the Kotlin/Compose + Room toolchain automatically.
2. (Optional) From the command line you can run `./gradlew tasks` or `./gradlew assembleDebug`; the wrapper jar is already included under `gradle/wrapper`.
3. Use the Android Studio device preview or plug in an emulator to run the app on an Android 8+ device.

If you prefer to work from the command line and do not have the Gradle CLI installed, install it via `sdk install gradle` (SDKMAN!) or `brew install gradle`, then run `gradle wrapper` if you ever want to regenerate the wrapper files locally.

## What's next

- Build richer document previews or detail views.
- Hook the chat bar up to the backend prompt engine you will plug in later.
- Wire document upload previews or link handling per your API.

Let me know the next feature you want to tackle and I'll continue expanding the scaffold.
