# Classroom Coursework Study Planner

## Requirements

- JDK 17 or newer to run the Gradle 9.2.1 wrapper.
- A Google account with access to the relevant Classroom courses and Google Calendar.

The application targets Java 11 bytecode. Use the Gradle wrapper so every device
uses the same Gradle version; no machine-specific JDK path is stored in the
project.

## Build and run

On Windows:

```powershell
.\gradlew.bat test
.\gradlew.bat run
```

On macOS or Linux:

```sh
./gradlew test
./gradlew run
```

The first wrapper run downloads Gradle if it is not already installed.

## How to setup Google OAuth simplified

1. Enable the Google Classroom API and Google Calendar API in the Google Cloud project.
2. Create an OAuth client of type **Desktop app** and download its JSON file.
3. Save the file as `src/main/resources/credentials.json`. This local file is
   ignored by Git and must not be committed.
4. Run the application and authorize the intended Google account in the browser. The app reads active courses and coursework, and creates study events on the primary calendar after you confirm the ranked plan.

The OAuth token is cached under `tokens/`. Delete `tokens/StoredCredential` and
run again after changing OAuth scopes or when you need to authorize a different
account. Students can view published coursework; teachers and domain admins can
view all coursework. For each active course, the planner asks for estimated
quarter points, ranks assignments using their points as a share of that total,
and uses a 0/1 knapsack selection in free calendar gaps before due dates. Work
time is estimated from assignment weight (10 minutes per percentage point,
bounded from 30 minutes to 4 hours). Free gaps are searched daily from 8:00 AM
to 10:00 PM in the computer's local time zone, including weekends. Coursework
without due dates cannot be ranked or scheduled and is skipped.
