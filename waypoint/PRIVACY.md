# Waypoint privacy policy

*Last updated: 14 December 2026*

Waypoint is a free, open-source navigation app (MIT licence). It is made by an individual developer, [Egotauron on GitHub](https://github.com/Egotauron). This policy covers the Waypoint app on Google Play and the builds published on GitHub.

**In short:** Waypoint has no accounts, no ads, no analytics and no servers of its own. Your trips, places and settings stay on your phone. To show maps, find places and plan routes, the app sends the locations involved to the map and routing services listed below. That's the only data that leaves your phone.

## What stays on your phone

- **Trips, saved places, favourites and settings.** They're stored only in the app on your phone. Android may include them in your phone's own backup to your Google account, if you've turned backups on.
- **Your location.** Waypoint uses it to show you on the map and to guide you while you navigate. It isn't stored on any server, and Waypoint keeps no location history.
- **The trip you're on.** While a trip is running, its route and how far it's got are saved on the phone, so it can carry on if Android closes the app. That file is deleted when the trip ends, and is left out of backups.
- **Contacts** (only if you allow access). Used to list the people you can call on WhatsApp from the map. Your contacts are read on the phone and never sent anywhere.
- **Notification access** (only if you allow it). Used to show what's playing and to control your music and calls from the map. Notifications are read on the phone and never sent anywhere.
- **Nearby devices / Bluetooth** (only if you allow it). Used to open Waypoint when the car you choose connects. The device list is read on the phone and never sent anywhere.

## What is sent to other services, and why

To do its job, Waypoint sends requests straight from your phone to these services. Each one gets only what it needs for that request, plus your phone's IP address, which every internet request includes. Waypoint sends no name, account, advertising ID or device ID.

| Service | What it receives | Why |
|---|---|---|
| [OpenFreeMap](https://openfreemap.org) | The map area you're looking at, and the areas along your route when you search for petrol, coffee and so on | Drawing the map and finding those places |
| [Stadia Maps](https://stadiamaps.com), with [Photon by komoot](https://photon.komoot.io) as backup | What you type in search, your current position (to show nearby results first), and the points you pick on the map | Finding places and addresses |
| [Valhalla (FOSSGIS)](https://valhalla.openstreetmap.de) or [Stadia Maps](https://stadiamaps.com) | Your start point, your stops and how you're travelling | Planning routes and re-routing during navigation |
| [Transport for London](https://tfl.gov.uk) | Start and end points of public transport legs in London, and the stops you wait at | London journeys and live arrivals |
| [Transitous](https://transitous.org) | Start and end points of public transport legs outside London | Public transport journeys |

These services have their own privacy policies, and some keep short-lived server logs (for example, Transitous deletes its logs after 2 days). Waypoint doesn't control these logs, and doesn't receive or keep any of this data itself.

When you choose *Open in Google Maps*, *Organic Maps* or *OsmAnd*, or call someone on WhatsApp, Waypoint passes your stops or the contact to that app. That app's own privacy policy then applies.

## Security

All requests to the services above use encrypted connections (HTTPS).

## Children

Waypoint isn't directed at children under 13 and doesn't knowingly collect data from them.

## Your choices

- You can refuse or remove location, contacts, notification and Bluetooth access at any time in Android's settings. The features that need them stop working, and everything else keeps working.
- To delete everything Waypoint stores, uninstall the app or clear its storage (Settings → Apps → Waypoint → Storage → Clear storage). The developer holds no data about you, so there's nothing else to delete.

## Changes and contact

If this policy changes, the new version will be published at this address with a new date. For questions, [open an issue on GitHub](https://github.com/Egotauron/Profile/issues) or use the contact email on the app's Google Play page.
