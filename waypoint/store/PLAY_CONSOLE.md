# Google Play Console: what to enter

Answers for each form in the Play Console, for the **play** version of Waypoint (`app.waypoint.maps`). They match the code as of December 2026. If a feature that sends data somewhere new is added, update the Data safety answers and [PRIVACY.md](../PRIVACY.md).

## One-time setup

1. **Developer account.** A personal account costs $25 once. New personal accounts must run a **closed test with at least 12 testers for 14 days in a row** before Play allows a production release. Plan for that.
2. **Create the app.** Name *Waypoint*, default language English (UK), **App**, **Free**. Free can't later be changed to paid, and it has to stay free anyway for Transitous.
3. **Play App Signing:** accept it. Upload `Waypoint-play.aab` from the latest [GitHub release](https://github.com/Egotauron/Profile/releases/latest). Every release CI builds is signed with your key, which Play uses as the **upload key**.
4. **Privacy policy URL:** `https://github.com/Egotauron/Profile/blob/main/waypoint/PRIVACY.md`. The app links to the same page from Settings → About.

## App content

### Privacy policy
The URL above.

### Ads
**No**, the app doesn't contain ads.

### App access
**All functionality is available without special access.** There's no login.

### Content rating
Fill in the questionnaire as a **Utility / Productivity / Navigation** app, answering *No* to every content question. Users can't talk to each other in the app. The WhatsApp button only opens WhatsApp. Expect *Everyone / PEGI 3*.

### Target audience
**18 and over** (or 13+). Choosing an adult audience avoids the Families policy requirements, and the app isn't made for children.

### News app
**No.**

### Government app / Financial features / Health
**No** / **None** / **None**.

### Data safety
Data leaves the phone only as requests to the map, search, routing and transit services. Play counts that as data **collected**. It also counts as **shared**, because those services aren't contracted to process data for you.

- *Does your app collect or share any of the required user data types?* **Yes**
- *Is all of the user data collected by your app encrypted in transit?* **Yes** (HTTPS everywhere)
- *Do you provide a way for users to request that their data is deleted?* **No**. There are no accounts, and nothing is kept on the developer's side. The policy explains how to clear the data on the phone.

| Data type | Collected | Shared | Processed ephemerally? | Required or optional | Purposes |
|---|---|---|---|---|---|
| **Location → Precise location** | Yes | Yes | No (the services may keep short-lived logs) | Required | App functionality |
| **Location → Approximate location** | Yes | Yes | No | Required | App functionality |
| **App activity → In-app search history** | Yes | Yes | No | Required | App functionality |

Leave everything else unticked. **Contacts**, **notifications** (music and calls) and **Bluetooth** are read on the phone only and never sent anywhere, so they're not "collected" in Play's sense. There are no device IDs, analytics or crash reports.

### Permissions declarations

- **Foreground service (location).** Play asks about `FOREGROUND_SERVICE_LOCATION`. Choose **Navigation**, and describe it as: *"Turn-by-turn navigation keeps the user's position and voice guidance running while the screen is off or another app is open. It starts only when the user taps Start, shows an ongoing notification, and stops when the trip ends."* Play asks for a **video**: record about 30 seconds of planning a trip, tapping Start, the notification appearing, then switching to another app while guidance continues.
- **Background location:** not needed. The app doesn't request `ACCESS_BACKGROUND_LOCATION`, so nothing to declare.
- **Accessibility:** not needed. The Play version doesn't include the accessibility service.
- **Contacts, phone calls, notification access, nearby devices:** no special declaration, but Play's review checks they're used as the in-app prompts say. Each is only requested when the user opens the feature that needs it.

### Android Auto
In **Release → Advanced settings → Form factors**, add **Android Auto** and accept its terms. Google then reviews the car screens against the car app quality guidelines for **navigation** apps. This review can take longer than the phone review and is the most likely to come back with change requests. Tick it after the phone app is approved, so it doesn't hold up the first release.

## Store listing

- **Short description (max 80 characters):** `Plan multi-stop trips by car, foot, bike or transit and follow them turn by turn.`
- **Full description:** list the features from the README. Don't name Google Maps, other than saying the app can *open a trip in Google Maps*. Don't call it "a better Google Maps": Play rejects listings that use other brands' names to promote an app.
- **Graphics:** 512×512 icon, 1024×500 feature graphic, at least 2 phone screenshots. Map screenshots must keep the "© OpenStreetMap contributors" credit visible.
- **Category:** Maps & Navigation. **Contact email:** required, and shown publicly.

## Each new release

1. Merge into `main`. CI builds and publishes `Waypoint-play.aab` on the GitHub release.
2. In the Play Console: **Production (or a testing track) → Create new release → upload the AAB → Review → Roll out**.

Uploading straight from CI would make even this step hands-off. It needs a Google Cloud service account linked to the Play Console, plus one repository secret. That can be added once the first release is live.
