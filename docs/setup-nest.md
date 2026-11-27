---
# GitHub Pages (Jekyll) front matter: publishes as
# https://landenlabs.github.io/all-HomeWx/setup-nest.html
layout: default
title: Set up Google Nest thermostat access
permalink: /setup-nest.html
---

# Set up Google Nest thermostat access

All HomeWx can show your Google Nest thermostat's indoor temperature and whether the
furnace or AC is running. This is part of the **wxdata** build only, a personal build that is
not published to the Play Store. Google does not offer a simple API key for Nest. You get access
through Google's **Device Access** program and the **Smart Device Management (SDM) API**,
which uses OAuth 2.0.

This guide walks through the whole one-time setup. Plan on 20 to 30 minutes. In the end you
will have four values:

| Value | What it is | Where it comes from |
|---|---|---|
| **Project ID** | A UUID identifying your Device Access project | [Step 1](#step-1-register-for-device-access) |
| **OAuth client ID** | `NNNNNNNNNNNN-xxxxxxxx.apps.googleusercontent.com` | [Step 4](#step-4-create-the-oauth-client-id-and-secret) |
| **OAuth client secret** | Starts with `GOCSPX-` | [Step 4](#step-4-create-the-oauth-client-id-and-secret) |
| **Refresh token** | A long token, starts with `1//` | [Step 7](#step-7-exchange-the-code-for-a-refresh-token) |

> **Keep these private.** The client secret and the refresh token together give read and
> control access to your thermostat. Don't post them, commit them to a public repository, or
> put them in screenshots.

## Contents

1. [Before you start](#before-you-start)
2. [Step 1: Register for Device Access](#step-1-register-for-device-access)
3. [Step 2: Create a Google Cloud project and enable the SDM API](#step-2-create-a-google-cloud-project-and-enable-the-sdm-api)
4. [Step 3: Configure the OAuth consent screen (Branding + Audience)](#step-3-configure-the-oauth-consent-screen-branding--audience)
5. [Step 4: Create the OAuth client ID and secret](#step-4-create-the-oauth-client-id-and-secret)
6. [Step 5: Connect the client ID to your Device Access project](#step-5-connect-the-client-id-to-your-device-access-project)
7. [Step 6: Authorize your home and get an authorization code](#step-6-authorize-your-home-and-get-an-authorization-code)
8. [Step 7: Exchange the code for a refresh token](#step-7-exchange-the-code-for-a-refresh-token)
9. [Step 8: Make the first device list call](#step-8-make-the-first-device-list-call)
10. [Step 9: Give the values to All HomeWx](#step-9-give-the-values-to-all-homewx)
11. [Troubleshooting](#troubleshooting)
12. [Token lifetime, quotas and revoking access](#token-lifetime-quotas-and-revoking-access)

---

## Before you start

You need:

- **A Google Nest thermostat** that is already set up in the **Google Home** app.
  Older thermostats still in the legacy Nest app must be migrated to a Google Account first.
- **A personal Google Account** (for example `@gmail.com`) that owns the home the thermostat
  is in. Google Workspace (company or school) accounts can't register for Device Access.
- **US$5** for the one-time, non-refundable Device Access registration fee.
- **A web browser** on a computer.
- **A terminal with `curl`** for steps 7 and 8. macOS and Linux include it; on Windows use
  PowerShell's `curl.exe`.

Use the **same Google Account** for every step. Mixing accounts is the most common cause of
confusing errors.

Two different Google consoles are involved. Keep both open in separate tabs:

| Console | URL | Used for |
|---|---|---|
| Device Access Console | <https://console.nest.google.com/device-access> | Project ID, linking the OAuth client |
| Google Cloud Console | <https://console.cloud.google.com> | SDM API, consent screen, OAuth client ID and secret |

---

## Step 1: Register for Device Access

1. Open the [Device Access Console](https://console.nest.google.com/device-access) and sign in.
2. Accept the **Google API Terms of Service** and the **Device Access Sandbox Terms of Service**.
3. Pay the **US$5** registration fee.
4. Click **Create project**.
   - Enter a project name, for example `All HomeWx`.
   - When asked for an **OAuth client ID**, you can skip it for now. You add it in
     [Step 5](#step-5-connect-the-client-id-to-your-device-access-project).
   - Leave **events (Pub/Sub)** disabled. All HomeWx polls the thermostat and doesn't need events.
5. Open the project. Copy the **Project ID** (a UUID like `xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx`)
   with the copy icon next to it. This is your **Project ID**.

![Device Access Console project page. The Project ID and OAuth client ID are blacked out.](images/nest/device-access-console.png)

The project starts in **Sandbox** mode, which allows up to 25 users across 5 homes.
That is plenty for personal use. Don't click **Apply for commercial development**.

---

## Step 2: Create a Google Cloud project and enable the SDM API

1. Open the [Google Cloud Console](https://console.cloud.google.com).
2. Use the project picker at the top to **create a new project**, for example `all-homewx`.
   Make sure the new project is selected in the picker for all of steps 2 to 4.
3. Go to **APIs & Services > Library**, search for **Smart Device Management API**, open it
   and click **Enable**.
   Direct link: <https://console.cloud.google.com/apis/library/smartdevicemanagement.googleapis.com>

**Don't skip this step.** Without it, everything up to [Step 8](#step-8-make-the-first-device-list-call)
seems to work, and then the device list call fails with `PERMISSION_DENIED ... Smart Device
Management API has not been used in project ... or it is disabled`.

---

## Step 3: Configure the OAuth consent screen (Branding + Audience)

The SDM API needs an OAuth consent screen. In the current Cloud Console this lives under
**Google Auth Platform** (older consoles call it **APIs & Services > OAuth consent screen**).

### 3a. Branding

Open **Google Auth Platform > Branding**
(<https://console.cloud.google.com/auth/branding>) and fill in:

| Field | Value |
|---|---|
| App name | Any name, for example `All HomeWx` |
| User support email | Your Google Account email (choose it from the list) |
| App logo | **Leave empty.** Uploading a logo starts a Google review. |
| Application home page | Any page you control, for example your GitHub Pages site |
| Application privacy policy link | A privacy policy URL, for example `https://landenlabs.github.io/all-HomeWx/privacy-policy.html` |
| Application terms of service link | Optional, can be empty |
| Authorized domains | The domain of the two links above, for example `landenlabs.github.io` |
| Developer contact information | Your email address |

Click **Save**.

### 3b. Audience: publish the app

Open **Google Auth Platform > Audience** (<https://console.cloud.google.com/auth/audience>).

- **User type** should be **External**.
- **Publishing status** starts as **Testing**. Click **Publish app** and confirm, so the
  status becomes **In production**.

![Google Auth Platform Audience page, still in Testing. The Publish app button is disabled until Branding is complete.](images/nest/cloud-audience.png)

**If Publish app is greyed out**, as in the screenshot, hover over it. Google requires an app
name, support email, home page URL and privacy policy URL on the **Branding** page first.
Go back to [3a](#3a-branding), fill in the missing fields, save, and try again.

**If Google says the app needs verification**, close that message without submitting
anything. For personal use with fewer than 100 users, an unverified app in production
works. You click past a warning once during authorization ([Step 6](#step-6-authorize-your-home-and-get-an-authorization-code)).

**Why publish instead of staying in Testing?** In Testing mode:

- Only accounts listed under **Test users** may sign in. Everyone else gets
  "Access blocked ... Error 403: access_denied".
- **Refresh tokens expire after 7 days**, so the thermostat would stop updating every week
  until you authorize again.

If you'd rather stay in Testing anyway, click **+ Add users** under **Test users** and add
your Google Account email. Expect to repeat steps 6 and 7 every week.

---

## Step 4: Create the OAuth client ID and secret

1. Open **Google Auth Platform > Clients** (or **APIs & Services > Credentials**) and click
   **Create client** (or **Create credentials > OAuth client ID**).
2. **Application type:** **Web application**. Don't choose Android, iOS or Desktop:
   the Device Access flow redirects to a web URL.
3. **Name:** anything, for example `All HomeWx Nest`.
4. **Authorized redirect URIs:** click **Add URI** and enter exactly:
   ```
   https://www.google.com
   ```
   No trailing slash, no path.
5. Click **Create**. A dialog shows the **Client ID** and **Client secret**.
   - Copy both now, or click **Download JSON** and keep that file somewhere private.
   - Newer consoles show the secret **only once**. If you lose it, add a new secret on the
     client's page.

---

## Step 5: Connect the client ID to your Device Access project

1. Back in the [Device Access Console](https://console.nest.google.com/device-access), open
   your project.
2. In **Project Info**, find **OAuth client ID** and use the ⋮ menu to add or edit it.
3. Paste the client ID from Step 4 and save.

**The client ID here must be the same one you use in steps 6 and 7.** If you deleted and
recreated the OAuth client in the Cloud Console, update it here too. A deleted client shows
up later as the error `deleted_client: The OAuth client was deleted`.

---

## Step 6: Authorize your home and get an authorization code

This step uses Google's **Partner Connections Manager (PCM)**: you, as the home owner, grant
your own Device Access project permission to read the thermostat.

### 6a. Build the authorization URL

Replace `PROJECT_ID` (Step 1) and `CLIENT_ID` (Step 4) in this URL. It is one line, with no
spaces:

```
https://nestservices.google.com/partnerconnections/PROJECT_ID/auth?redirect_uri=https://www.google.com&access_type=offline&prompt=consent&client_id=CLIENT_ID&response_type=code&scope=https://www.googleapis.com/auth/sdm.service
```

- `access_type=offline` and `prompt=consent` are what make Google return a **refresh token**
  in Step 7. Don't remove them.
- `redirect_uri` must exactly match the redirect URI from Step 4.

### 6b. Walk through the screens

Open the URL in a browser that is signed in to the Google Account that owns the home.

**1. Choose an account.** If you have several Google Accounts, pick the one that owns the
home.

**2. Google Nest permissions (PCM).** Your home's name appears at the top, followed by your
devices.

![Google Nest permissions page. Both switches must be on before Next is enabled. The home name is blacked out.](images/nest/pcm-permissions.png)

- Turn on **STEP 1: Allow ... to see information about your home**.
- Turn on **STEP 2: Allow ... to access and control your thermostat** for each thermostat.
  It says "control", but All HomeWx only reads data. The API returns no device without it.
- **Next** stays greyed out until at least one device is on. Click **Next**.

**3. Access blocked?** If you see this page, the consent screen is still in **Testing** and
your account is not a test user. Go back to [Step 3b](#3b-audience-publish-the-app), publish
the app (or add yourself as a test user), then start Step 6 again with a fresh tab.

![Access blocked: the app has not completed the Google verification process, Error 403 access_denied. The account is blacked out.](images/nest/access-blocked.png)

**4. "Google hasn't verified this app".** This warning is expected for a personal project.
Click **Advanced**, then **Go to *your app name* (unsafe)**.

**5. "... wants access to your Google Account".** Click **Continue**. The warning about
access possibly being lost applies to public apps waiting for verification, not to a
personal project with a single user.

![Consent screen for the unverified app, with Cancel and Continue buttons. The account is blacked out.](images/nest/unverified-consent.png)

**6. Confirm your choices.** If a final screen lists permissions with checkboxes, make sure
they are checked and click **Allow** or **Continue**.

### 6c. Copy the code from the address bar

The browser ends up on **google.com**. It looks like a normal Google page, but the address
bar now holds the authorization code:

```
https://www.google.com/?iss=https://accounts.google.com&code=4/0AXXXXXXXXXXXXXXXXXXXX&scope=https://www.googleapis.com/auth/sdm.service
```

The authorization code is the text **after `code=` and before the next `&`**. It usually
starts with `4/0A`.

- **The code is single-use and expires within minutes.** Do Step 7 right away.
- If it expires or you use it twice, repeat Step 6 from 6a. You don't need to redo steps 1 to 5.

---

## Step 7: Exchange the code for a refresh token

Run this in a terminal, replacing `CLIENT_ID`, `CLIENT_SECRET` and `AUTH_CODE`. Keep it on
one line. It works in bash, zsh and tcsh:

```
curl -s -X POST https://www.googleapis.com/oauth2/v4/token --data-urlencode "client_id=CLIENT_ID" --data-urlencode "client_secret=CLIENT_SECRET" --data-urlencode "code=AUTH_CODE" -d grant_type=authorization_code --data-urlencode "redirect_uri=https://www.google.com"
```

`--data-urlencode` matters: the `/` in a code like `4/0A...` must be encoded. If you copied
the code from the address bar and it contains `%2F`, change that back to `/` first.

A successful response looks like this:

```json
{
  "access_token": "ya29.a0A...",
  "expires_in": 3599,
  "refresh_token": "1//0g...",
  "scope": "https://www.googleapis.com/auth/sdm.service",
  "token_type": "Bearer"
}
```

- **`refresh_token`** is the long-lived value you need. Save it. Google sends it **only on
  this first exchange**. If it's missing, check that the URL in 6a had
  `access_type=offline&prompt=consent`, then repeat Step 6.
- **`access_token`** lasts one hour. Use it for Step 8. All HomeWx gets its own access
  tokens from the refresh token as needed.

To get a fresh access token from the refresh token later:

```
curl -s -X POST https://www.googleapis.com/oauth2/v4/token --data-urlencode "client_id=CLIENT_ID" --data-urlencode "client_secret=CLIENT_SECRET" --data-urlencode "refresh_token=REFRESH_TOKEN" -d grant_type=refresh_token
```

---

## Step 8: Make the first device list call

**This step is required.** Google doesn't finish authorization, or list the connection in
PCM, until the project makes its first `devices.list` call. Replace `PROJECT_ID` and
`ACCESS_TOKEN`:

```
curl -s -H "Authorization: Bearer ACCESS_TOKEN" https://smartdevicemanagement.googleapis.com/v1/enterprises/PROJECT_ID/devices
```

A working setup returns your thermostat (IDs shortened):

```json
{
  "devices": [
    {
      "name": "enterprises/PROJECT_ID/devices/DEVICE_ID",
      "type": "sdm.devices.types.THERMOSTAT",
      "traits": {
        "sdm.devices.traits.Connectivity": { "status": "ONLINE" },
        "sdm.devices.traits.Temperature": { "ambientTemperatureCelsius": 21.4 },
        "sdm.devices.traits.Humidity": { "ambientHumidityPercent": 40 },
        "sdm.devices.traits.ThermostatMode": { "mode": "HEAT", "availableModes": ["HEAT", "COOL", "HEATCOOL", "OFF"] },
        "sdm.devices.traits.ThermostatHvac": { "status": "OFF" },
        "sdm.devices.traits.ThermostatTemperatureSetpoint": { "heatCelsius": 21.1 },
        "sdm.devices.traits.ThermostatEco": { "mode": "OFF", "heatCelsius": 13.5, "coolCelsius": 28 },
        "sdm.devices.traits.Settings": { "temperatureScale": "FAHRENHEIT" }
      },
      "parentRelations": [
        { "parent": "enterprises/PROJECT_ID/structures/STRUCTURE_ID/rooms/ROOM_ID", "displayName": "Living Room" }
      ]
    }
  ]
}
```

What All HomeWx reads from this response:

| Shown as | Trait and field | Notes |
|---|---|---|
| Indoor temperature | `Temperature.ambientTemperatureCelsius` | Always Celsius in the API; converted for display |
| Furnace / AC running | `ThermostatHvac.status` | `HEATING`, `COOLING` or `OFF` (idle) |
| Thermostat mode | `ThermostatMode.mode` | `HEAT`, `COOL`, `HEATCOOL` or `OFF` |
| Target temperature | `ThermostatTemperatureSetpoint.heatCelsius` / `coolCelsius` | Only the setpoints for the current mode are present |
| Online | `Connectivity.status` | `ONLINE` or `OFFLINE` |

A missing trait means it's currently unavailable, for example no setpoint while the mode is
`OFF`. The furnace often starts a little after a mode or setpoint change, so `HEATING` can
show up a minute or two later.

---

## Step 9: Give the values to All HomeWx

The Nest thermostat tab is in the **wxdata** build of All HomeWx only. It is a personal build
and is not in the Play Store app.

### In the app (any wxdata build)

1. Open **Settings** (the gear icon) and go to **Accounts & Feeds**.
2. Next to **Google Nest thermostat**, tap **Edit**.
3. Fill in all four fields: **Device Access project ID**, **OAuth client ID**,
   **OAuth client secret** and **Refresh token**. All four are needed; a partial set can't
   sign in, so the dialog won't save one.
4. Tap **Save**. The status line changes to "Connected - adds the Nest tab". Return to the main
   screen: a thermostat icon appears at the end of the tab bar.

The values are stored on the tablet only, encrypted with the Android Keystore, and are left
out of a settings export. **Clear** removes them and hides the tab again.

The tab fills in as the thermostat is polled every 3 minutes, so a new install starts with a
"Collecting readings" note and an empty chart. Readings are kept for 30 days.

### Pre-filled in a wxdata debug build (developers)

A **wxdata debug** build can pre-fill the dialog from the project's `local.properties` file
(it's git-ignored and never committed). No other build, and no release build, carries these:

```
NEST_PROJECT_ID=xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx
NEST_CLIENT_ID=NNNNNNNNNNNN-xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx.apps.googleusercontent.com
NEST_CLIENT_SECRET=GOCSPX-xxxxxxxxxxxxxxxxxxxxxxxxxxxx
NEST_REFRESH_TOKEN=1//0gxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx
```

- No quotes and no spaces around `=`. A trailing space is stripped by the build, but older
  builds sent it along and Google rejected the secret with `invalid_client`.
- Rebuild after changing the file. A value saved in the Settings dialog takes priority.

To check the setup on an Android device or emulator, run the on-device test. It reads the
thermostat and logs the values under the tag `NestDeviceTest` (in the standard flavor it
skips, because that build has no Nest credentials):

```
./gradlew :app:connectedWxdataDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.landenlabs.homewx.data.NestApiClientDeviceTest
```

If more than one device is connected, choose one first. In bash or zsh use
`export ANDROID_SERIAL=emulator-5554`; in tcsh use `setenv ANDROID_SERIAL emulator-5554`.
The test installs a debug build and removes it afterwards, so don't point it at a device
that has the Play Store version installed.

---

## Troubleshooting

| Where | Error or symptom | Cause | Fix |
|---|---|---|---|
| Step 6 | Nest page says the project or client is invalid, or a PCM error | Client ID in the URL doesn't match the Device Access project, or Project ID is wrong | Compare with [Step 5](#step-5-connect-the-client-id-to-your-device-access-project). See Google's [PCM error reference](https://developers.google.com/nest/device-access/reference/errors/pcm). |
| Step 6 | **Next** stays greyed out | No device permission is turned on | Turn on both STEP 1 and STEP 2 switches |
| Step 6 | **Access blocked ... Error 403: access_denied** | Consent screen in Testing and your account isn't a test user | [Step 3b](#3b-audience-publish-the-app): publish, or add yourself as a test user |
| Step 3b | **Publish app** greyed out | Branding is incomplete | Fill in app name, support email, home page and privacy policy ([3a](#3a-branding)) |
| Step 6 | **redirect_uri_mismatch** | Redirect URI isn't exactly `https://www.google.com` on the client | Fix it on the client ([Step 4](#step-4-create-the-oauth-client-id-and-secret)); no trailing slash |
| Step 6 | **Missing required parameter: scope** | `scope` was cut off when copying the URL | Use the full URL from [6a](#6a-build-the-authorization-url) |
| Step 7 | `deleted_client` | The client ID was deleted in the Cloud Console | Use the current client in steps 5 to 7 |
| Step 7 | `invalid_client` | Client secret doesn't belong to this client ID, or has a stray space | Copy the secret again from the client's page or downloaded JSON |
| Step 7 | `invalid_grant` | Code already used, expired, or copied incompletely | Repeat [Step 6](#step-6-authorize-your-home-and-get-an-authorization-code) and exchange the new code right away |
| Step 7 | No `refresh_token` in the response | `access_type=offline&prompt=consent` missing from the URL | Repeat Step 6 with the full URL |
| Step 8 | `PERMISSION_DENIED ... Smart Device Management API has not been used in project` | SDM API not enabled | Enable it ([Step 2](#step-2-create-a-google-cloud-project-and-enable-the-sdm-api)), wait a few minutes, retry. The refresh token is still valid. |
| Step 8 | `{}` or an empty device list | The thermostat switch was off in PCM | Turn it on at [PCM](https://nestservices.google.com/partnerconnections) |
| Step 8 | `UNAUTHENTICATED` | Access token expired (1 hour) | Get a new one with the refresh-token command in [Step 7](#step-7-exchange-the-code-for-a-refresh-token) |
| Later | Updates stop after about a week | App still in **Testing**, so the refresh token expired | Publish ([Step 3b](#3b-audience-publish-the-app)), then repeat steps 6 and 7 |
| Later | `RESOURCE_EXHAUSTED` | Too many requests | SDM allows only a few requests per minute; poll every few minutes at most |

---

## Token lifetime, quotas and revoking access

- **Access token:** about 1 hour. Requested again automatically from the refresh token.
- **Refresh token:** doesn't expire while the app is **In production** and in use. It does
  expire after **7 days** if the app is in **Testing**, after **6 months** without use, or
  when you change your Google password or revoke access.
- **Quota:** the SDM API is rate-limited, roughly 5 device requests per minute per user.
  All HomeWx polls every few minutes.
- **Change or revoke access:** open <https://nestservices.google.com/partnerconnections>,
  select the project, and toggle permissions or click **Unlink your Google Account**.
  You can also remove the app at <https://myaccount.google.com/permissions>.
  After unlinking, the refresh token stops working; repeat steps 6 to 8 to reconnect.

## References

- Google Device Access: [Get started](https://developers.google.com/nest/device-access/get-started)
- Google Device Access: [Authorize an account](https://developers.google.com/nest/device-access/authorize)
- [Thermostat device guide](https://developers.google.com/nest/device-access/api/thermostat)
- [ThermostatHvac trait](https://developers.google.com/nest/device-access/traits/device/thermostat-hvac)
- [Using OAuth 2.0 to access Google APIs](https://developers.google.com/identity/protocols/oauth2)
