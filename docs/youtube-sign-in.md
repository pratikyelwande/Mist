# YouTube sign-in on Android

Mist opens the Google account picker when you tap **Connect YouTube Music**. Choose an account, review Google’s permission request, then confirm the YouTube channel. You can cancel at either prompt. To change accounts, go to **Settings → YouTube Music → Switch Google account**.

Mist asks for `youtube.readonly` and calls [channels.list](https://developers.google.com/youtube/v3/docs/channels/list) with `mine=true`. It saves the selected device account name and the verified channel’s ID, title, handle and photo URL in local preferences. Mist excludes the session from exported backups. Google Play services manages access tokens. Mist does not store the tokens or pass them to the player.

On return, Mist checks the same account and channel without launching a consent screen. If access is revoked or the channel is gone, tap **Reconnect YouTube**. A temporary connection failure leaves the saved selection intact. Disconnecting in Mist removes the local selection. To revoke Google’s permission, use [Google Account connections](https://myaccount.google.com/connections).

The device grant identifies your channel. Existing YouTube Music library and history sync still require a Music session. An existing Music session continues working after an update. You can use **Cookie Login** in Settings to replace a device connection with a Music session.

## Configure a build

1. In the Google Cloud project for Mist, [enable YouTube Data API v3](https://console.cloud.google.com/apis/library/youtube.googleapis.com). Configure [Google Auth Platform](https://console.cloud.google.com/auth/overview) branding, audience and data access. Add `https://www.googleapis.com/auth/youtube.readonly` and any required test users.
2. Run `bash gradlew :app:signingReport`. In [Clients](https://console.cloud.google.com/auth/clients), register an **Android** OAuth client for each application ID and signing certificate SHA-1 that will be installed. For a standard Mist build the ID is `com.pratikyelwande.mist`. Use the certificate that signs the installed APK, including the Play app signing certificate when applicable. See [Android authorization setup](https://developer.android.com/identity/authorization).
3. Use an Android device with Google Play services. The Android client is matched by package and certificate. No OAuth client secret belongs in the APK or repository. Check the project’s verification requirements before distributing a build.

## Check the flow

- On a clean test profile with one account, check that the picker appears and the channel is confirmed before the account appears in Mist. Repeat with two accounts.
- Cancel the picker and then cancel Google consent. Check that Guest mode is available and a previous channel survives a cancelled switch.
- Reopen Mist. Check that a valid account returns without prompts. Repeat offline and reconnect to the network.
- Switch accounts and verify channel IDs, including for channels with identical titles. Check that the previous library is absent and playback and the queue have not changed.
- Revoke access in Google Account connections. Return to Mist, check for **Reconnect YouTube**, reconnect, then disconnect and reopen Mist.
