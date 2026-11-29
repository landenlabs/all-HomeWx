---
# GitHub Pages (Jekyll) front matter: publishes as
# https://landenlabs.github.io/all-HomeWx/setup-drive.html
layout: default
title: Set up Google Drive upload
permalink: /setup-drive.html
---

# Set up Google Drive upload

All HomeWx can upload the history it saves (indoor sensors, river gauges, hourly and daily
weather, daily snapshots and Nest thermostat samples) to your Google Drive once a day, as CSV
files you can open in Google Sheets or Excel. This is part of the **wxdata** build only.

Files land in **My Drive / HomeWx / *device* / *date***: one folder per device, one folder per
day inside it, and one file per table:

```
HomeWx/
  Kitchen/
    2026-11-28/
      manifest.json
      sensor_reading_2026-11-28.csv
      river_reading_2026-11-28.csv
      weather_metrics_2026-11-28.csv
      weather_metrics_daily_2026-11-28.csv
      daily_snapshot_2026-11-28.csv
      nest_sample_2026-11-28.csv
      nest_hourly_2026-11-28.csv
  Office/
    ...
```

The **device folder name** is set in the Google Drive dialog. It defaults to the Android device
name (Settings > About tablet > Device name). Several tablets can use the same Google account,
but each needs a different name, and Samsung tablets of the same model start with the same
default. Renaming a device later renames its existing Drive folder.

Tables with no rows for that day are skipped. Times are in the `timestamp_millis` /
`day_start_millis` columns as Unix epoch milliseconds. In Google Sheets,
`=A2/86400000+DATE(1970,1,1)` turns one into a UTC date-time.

## Sensor and river files

`sensor_reading` and `river_reading` keep the device id (`sensor_id` = Govee MAC address,
`site_id` = USGS site number) and add a readable name as the last column:

- `sensor_name`: the label set in Settings > Sensors, else the room name from Govee.
- `site_name`: the label set in Settings > Rivers, else the USGS site name.

The name is filled in when the file is made, so renaming a sensor changes the name in later
files, including re-uploads of earlier days. Backups match rows by id, so names don't affect
restoring.

## Nest files

- **`nest_sample`** has one row per thermostat poll (every 3 minutes): indoor temperature,
  setpoints, mode, `hvac_status` (HEATING / COOLING / OFF), and the outside conditions at that
  moment. `outdoor_feels_f` and `wind_speed_mph` come from the weather provider.
  `outdoor_temp_f` comes from the Govee sensor when Settings uses a sensor for the current
  temperature, otherwise from the weather provider.
- **`nest_hourly`** is computed from those samples, one row per thermostat per hour:

| Column | Meaning |
|---|---|
| `hour_local` | Start of the hour, local time (`2026-11-28 07:00`) |
| `run_minutes` | Furnace + AC run time in the hour, whole minutes. The same number as the Nest tab's "Ran" column |
| `heat_minutes`, `cool_minutes` | Run time split by heating and cooling, to 0.1 minute |
| `known_minutes` | How much of the hour had data. Run columns are blank when this is 0 (app not running or thermostat offline), because "no data" isn't "off" |
| `samples` | Polls in the hour (about 20) |
| `avg_indoor_f` | Mean indoor temperature |
| `heat_setpoint_f`, `cool_setpoint_f`, `mode`, `eco` | Thermostat settings in force at the end of the hour |
| `avg_outdoor_feels_f`, `avg_outdoor_temp_f`, `avg_wind_mph` | Means over the hour's polls |

`nest_hourly` is in Share and Drive uploads but not in the backup zip, since it is rebuilt from
`nest_sample`.

## File format and versions

Each CSV starts with a header row naming its columns. `manifest.json` in each day folder lists
the device, app version, time zone, and each table's **schema version** and row count:

```json
{ "device": "Kitchen", "day": "2026-11-28", "appVersion": "6.11.26",
  "tables": { "nest_sample": { "schema": 2, "rows": 480, "file": "nest_sample_2026-11-28.csv" } } }
```

When a table gains columns, they are added at the end and its schema number goes up; file names
stay the same. Read columns by header name, not position, and newer files keep working. Only a
breaking change (a column removed, renamed, or changed in meaning or units) changes a file
name, for example `nest_sample_2026-11-28_v3.csv`.

## How the upload works

- A day is uploaded after it ends (about 20 minutes past midnight). If the tablet was off or
  offline, the next run catches up, going back up to 7 days.
- On the first run, it uploads the last 7 complete days. Sensor and river history is only
  kept for 7 days and hourly weather for 3, so older days have only the daily tables.
- **Settings > Backup > Upload now** sends any missed days plus **today so far**. Tomorrow's
  run replaces today's partial files with the full day.
- Uploading a day again replaces its files, so you never get duplicates.
- HomeWx uses the `drive.file` scope. It can only see and change files it created itself.
  It can't read anything else in your Drive.

---

## Before you start

You need a Google Cloud **OAuth client** (a client ID and client secret). If you already set up
the Nest thermostat ([setup-nest.html](setup-nest.html)), reuse that client: same Cloud
project, same client ID and secret. Otherwise, do
[Steps 2 to 4 of the Nest guide](setup-nest.html#step-2-create-a-google-cloud-project-and-enable-the-sdm-api)
first. You can skip the SDM API and Device Access parts; you only need the consent screen
(published **In production**) and a **Web application** client with the redirect URI
`https://www.google.com`.

You also need a terminal with `curl`.

> **Keep the refresh token private.** With the client secret, it lets anyone write files into
> your Drive (only in folders HomeWx created).

---

## Step 1: Enable the Google Drive API

In the [Google Cloud Console](https://console.cloud.google.com), with your project selected,
go to **APIs & Services > Library**, search for **Google Drive API**, and click **Enable**.

Direct link: <https://console.cloud.google.com/apis/library/drive.googleapis.com>

## Step 2: Add the drive.file scope to the consent screen

Open **Google Auth Platform > Data Access** (<https://console.cloud.google.com/auth/scopes>),
click **Add or remove scopes**, tick `.../auth/drive.file` ("See, edit, create and delete only
the specific Google Drive files you use with this app") and click **Update**, then **Save**.

`drive.file` is a non-sensitive scope, so it doesn't need Google verification.

## Step 3: Get an authorization code

Replace `CLIENT_ID` in this URL and open it in a browser. It is one line:

```
https://accounts.google.com/o/oauth2/v2/auth?client_id=CLIENT_ID&redirect_uri=https://www.google.com&response_type=code&scope=https://www.googleapis.com/auth/drive.file&access_type=offline&prompt=consent
```

1. Sign in with the Google Account whose Drive should get the files.
2. If you see "Google hasn't verified this app", click **Advanced > Go to ... (unsafe)**.
   It's your own app.
3. Allow access.
4. You land on google.com. Copy the `code=` value from the address bar, stopping before the
   next `&`. It starts with `4/` and is single-use and short-lived, so do Step 4 right away.

## Step 4: Exchange the code for a refresh token

Replace the three values and run:

```
curl -X POST https://oauth2.googleapis.com/token -d client_id=CLIENT_ID -d client_secret=CLIENT_SECRET -d code=AUTH_CODE -d grant_type=authorization_code -d redirect_uri=https://www.google.com
```

Copy `refresh_token` from the response. It starts with `1//`.

If the response has no `refresh_token`, the URL in Step 3 was missing `access_type=offline`
or `prompt=consent`. Repeat Step 3 with the full URL.

## Step 5: Give the token to All HomeWx

**Settings > Accounts & Feeds > Google Drive upload > Edit**:

- **Refresh token**: the value from Step 4.
- **Client ID / secret**: leave both blank to reuse the Nest client. Fill in both if you made a
  separate client.

Save. The first upload starts within a minute or so. Check
**Settings > Backup > Google Drive daily upload** for the status, or tap **Upload now**.

For debug builds of the wxdata flavor you can instead put the values in `local.properties`:

```
DRIVE_REFRESH_TOKEN=1//...
# optional, defaults to the NEST_ client:
DRIVE_CLIENT_ID=
DRIVE_CLIENT_SECRET=
```

---

## Troubleshooting

| Message | Cause and fix |
|---|---|
| `invalid_grant` | The refresh token was revoked or expired. A consent screen still in **Testing** expires tokens after 7 days; publish it, then repeat Steps 3 to 5. |
| `invalid_client` | Wrong client ID or secret, or a stray space. The token must come from the same client the app uses. |
| `HTTP 403 ... Google Drive API has not been used in project` | Do Step 1. |
| `HTTP 403 ... insufficient authentication scopes` | The token was minted without `drive.file`; repeat Step 3 with the URL above. |

## Revoking access

Remove the app under <https://myaccount.google.com/permissions>, or clear the Google Drive entry
in Settings. Files already uploaded stay in your Drive.
