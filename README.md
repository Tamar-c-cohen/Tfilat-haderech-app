# Tefilat HaDerech

An Android app that reminds drivers to say Tefilat HaDerech (the Traveler's Prayer) once they have left the city.

- Detects when Waze is running and follows the drive with GPS
- Checks OpenStreetMap data to tell when the built-up area is behind you
- Announces the reminder aloud in Hebrew and opens the prayer text with one tap
- Alerts once a day by default, counting the day from dawn (alot hashachar) rather than midnight

Location is sent to public OpenStreetMap (Overpass) servers for the map check.

Built with Kotlin and the plain Android framework, with no external libraries. Requires Android 8.0 or later.

To build: `./gradlew assembleDebug`
