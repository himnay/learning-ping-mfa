# <span style="color:hsl(204,80%,58%)">learning-ping-mfa — a second factor through the PingOne API</span>

Your app already checks the password. Now it should also ask for a code from the user's phone, without
sending codes and managing phones itself. [PingOne MFA](https://developer.pingidentity.com/pingone-api/mfa/introduction.html),
a cloud service from Ping Identity, does that part. This project is a small Spring Boot service that calls
it: it pairs a device with a user, sends a code, and checks the code the user typed.

> This is a teaching project. Its own endpoints have no login, so run it only on your own machine.
> [Section 3](#calling-app) and [section 9](#security-notes) say what a real system must add.

<a id="table-of-contents"></a>
## <span style="color:hsl(141,80%,58%)"><a name="h-00-table-of-contents"><img src="images/icons/heading/README/00-table-of-contents.svg" height="36" align="middle" alt="Table of contents"></a></span>

1. 📖 [Four words you need](#four-words)
2. 🔄 [How a check works](#mfa-flow-end-to-end)
3. 🔗 [What the calling app must do itself](#calling-app)
4. 📱 [Pairing a device](#device-pairing-and-face-verification)
    - 4.1 [Phone number, email or authenticator app](#remote-devices)
    - 4.2 [The PingOne mobile app, and where the face scan happens](#native-app)
5. 🧭 [Where this fits in a login](#where-it-fits)
6. 🏗️ [How the service talks to PingOne](#architecture)
    - 6.1 [The worker token](#worker-token)
    - 6.2 [Whose fault is an error?](#errors)
7. 🔑 [Set it up and run it](#pingone-setup)
8. 📡 [REST API and tests](#rest-api)
9. 🔒 [Security notes](#security-notes)
10. 📚 [Further reading](#references)

---

<a id="four-words"></a>
## <span style="color:hsl(56,80%,50%)">1. 📖 <a name="h-01-four-words-you-need"><img src="images/icons/heading/README/01-four-words-you-need.svg" height="36" align="middle" alt="Four words you need"></a></span>

<img src="images/tables/README/four-words-you-need.webp" width="700" alt="Table: Four words you need (Environment, User, Device, Worker)">

<details><summary>Table as text (to search, copy and use the links)</summary>

<!-- title: Four words you need -->
| Word | Meaning |
|---|---|
| **Environment** | Your separate area in PingOne, with its own users and policies. Its ID is part of every address |
| **User** | A person in that environment. This service works only with users who already exist there |
| **Device** | Something a user can prove to have: a phone number, an email address, an authenticator app (TOTP) or the PingOne mobile app |
| **Worker** | An application that logs in as itself, not for a user. This service is a worker |

</details>

---

<a id="mfa-flow-end-to-end"></a>
## <span style="color:hsl(6,80%,58%)">2. 🔄 <a name="h-02-how-a-check-works"><img src="images/icons/heading/README/02-how-a-check-works.svg" height="36" align="middle" alt="How a check works"></a></span>

A check is called a **device authentication** in PingOne. It has an ID and a status, and it goes through
two calls: one starts it, one brings the code. In this example the user has paired a phone number.

<img src="images/diagrams/readme-01-how-a-check-works.jpg" width="1000" alt="How a check works">

The code never passes through this service on its way to the user. PingOne creates it, sends it and
decides whether it was right.

The status says what comes next:

<img src="images/tables/README/the-status-says-what-comes-next.webp" width="700" alt="Table: The status says what comes next (OTP_REQUIRED, PUSH_CONFIRMATION_REQUIRED, DEVICE_SELECTION_REQUIRED, COMPLETED, FAILED)">

<details><summary>Table as text (to search, copy and use the links)</summary>

<!-- title: The status says what comes next -->
| Status | Meaning |
|---|---|
| `OTP_REQUIRED` | The user has to enter a code |
| `PUSH_CONFIRMATION_REQUIRED` | The user has to approve a message in the PingOne mobile app |
| `DEVICE_SELECTION_REQUIRED` | The user has several devices and one must be chosen |
| `COMPLETED` | The second factor is proven |
| `FAILED` | It isn't, and this check is over |

</details>

This service covers the first case. It has no endpoint to choose a device or to ask for the result of a
push message.

---

<a id="calling-app"></a>
## <span style="color:hsl(170,80%,58%)">3. 🔗 <a name="h-03-what-the-calling-app-must-do-itself"><img src="images/icons/heading/README/03-what-the-calling-app-must-do-itself.svg" height="36" align="middle" alt="What the calling app must do itself"></a></span>

PingOne answers one question: did *this user* pass *this check*? It doesn't know who is logging in to your
app. Connecting the two is your job, and a mistake here makes the second factor worthless.

Think of an attacker who has stolen Alice's password. They also have an account of their own. They enter
Alice's password, start a check for *their own* user, pass it with their own phone, and hand your app a
genuine `COMPLETED`. If the app looks only at the status, the attacker is now logged in as Alice.

So the app has to:

1. **Take the user ID from its own session**, from the password step, and never from the request.
2. **Keep the authentication ID in that session.** The browser sends only the code, not the ID.
3. **Accept only `COMPLETED`.** An HTTP `200` alone doesn't mean that the check was passed.
4. **Use each result once,** and then give the session a new ID.

---

<a id="device-pairing-and-face-verification"></a>
## <span style="color:hsl(320,80%,58%)">4. 📱 <a name="h-04-pairing-a-device"><img src="images/icons/heading/README/04-pairing-a-device.svg" height="36" align="middle" alt="Pairing a device"></a></span>

Before a device can be used, it must be connected with the user. This moment deserves as much care as the
login: whoever can pair a device can pass every later check. Ask for an existing factor first, or at least
for a fresh login.

<a id="remote-devices"></a>
### <span style="color:hsl(20,80%,58%)">4.1 Phone number, email or authenticator app</span>

`POST /users/{userId}/devices` sends the type and, for `SMS`, `VOICE` and `EMAIL`, the number or address.
The answer contains the device's status:

- **`ACTIVE`**: it can be used now.
- **`ACTIVATION_REQUIRED`**: the user must first prove that the device is theirs, by entering a code.

This service has **no endpoint for that activation code**. For type `TOTP` something else is missing too:
an authenticator app needs the secret, and the service returns only `id`, `type`, `status` and `nickname`.
So a TOTP device can be created here, but not put to use.

<a id="native-app"></a>
### <span style="color:hsl(80,80%,50%)">4.2 The PingOne mobile app, and where the face scan happens</span>

The PingOne mobile app is paired the other way round. PingOne's documentation says that such a device can't
be created with the call above. Instead, the server creates a **pairing key**, the user scans it as a QR
code or opens it as a link, and the app registers itself with PingOne.

Later, PingOne sends a push message, and the user approves it in the app, for example with a fingerprint or
a look at the camera. **That scan never reaches a server like this one.** The phone does the comparison, and
only the answer, approved or denied, travels on. The server sees no more than a changed status.

---

<a id="where-it-fits"></a>
## <span style="color:hsl(48,80%,50%)">5. 🧭 <a name="h-05-where-this-fits-in-a-login"><img src="images/icons/heading/README/05-where-this-fits-in-a-login.svg" height="36" align="middle" alt="Where this fits in a login"></a></span>

A good login doesn't ask for a second factor every time. It looks at signals such as the place, the device
and the risk, and then lets the user in, asks for more, or refuses. This service is the "require MFA" in the
middle, after that decision:

<p align="center">
  <img src="image/risk-based-mfa.png" alt="Signals (user and location, device, application, real-time risk) feed a decision: allow access, require MFA, or block access, before reaching apps and data" width="620"/>
</p>

<p align="center"><sub>Picture: <a href="https://learn.microsoft.com/entra/identity/authentication/howto-mfa-getstarted">Microsoft Entra documentation</a>, © Microsoft. The idea is the same with PingOne policies.</sub></p>

There are two ways to use PingOne for it:

<img src="images/tables/README/there-are-two-ways-to-use-pingone-for-it.webp" width="700" alt="Table: There are two ways to use PingOne for it (Who shows the pages, Who checks the password and makes the decision, Who connects user, session and result, Fits)">

<details><summary>Table as text (to search, copy and use the links)</summary>

<!-- title: There are two ways to use PingOne for it -->
| | PingOne's own login pages | The MFA API (this project) |
|---|---|---|
| Who shows the pages | PingOne. The browser is redirected there, with OpenID Connect | Your app |
| Who checks the password and makes the decision | PingOne, by its policies | Your app |
| Who connects user, session and result | PingOne | **You**, see [section 3](#calling-app) |
| Fits | Most web and mobile logins | An existing login that needs a second factor, or a program without a browser |

</details>

If you can choose, let PingOne do the whole login. There is less to get wrong.

---

<a id="architecture"></a>
## <span style="color:hsl(193,80%,58%)">6. 🏗️ <a name="h-06-how-the-service-talks-to-pingone"><img src="images/icons/heading/README/06-how-the-service-talks-to-pingone.svg" height="36" align="middle" alt="How the service talks to PingOne"></a></span>

<img src="images/diagrams/readme-02-how-the-service-talks-to-pingone.jpg" width="1000" alt="How the service talks to PingOne">

PingOne has two domains: one for logins and checks (`auth`) and one for managing data (`api`).
`PingOneClientConfig` therefore creates two [`RestClient`][RestClient]s. `PingOneMfaClient` uses them and is
the only class that knows PingOne's addresses and formats.

One of these formats is unusual. The code is sent with a `POST` to the authentication itself, and PingOne
recognises what is meant only by the content type, `application/vnd.pingidentity.otp.check+json`. Plain
JSON is refused.

<a id="worker-token"></a>
### <span style="color:hsl(20,80%,58%)">6.1 The worker token</span>

Every call needs an access token. The service gets it with its own ID and secret, the OAuth grant called
**client credentials**. No user and no browser are involved.

`PingOneMfaClient` contains no code for this. An
[`OAuth2ClientHttpRequestInterceptor`][OAuth2ClientHttpRequestInterceptor] from Spring Security adds the
token to each request:

- The token is fetched with the first call and then reused until it expires.
- If PingOne answers `401` earlier, for example because the token was revoked, the token is thrown away.
  That one call fails, and the next one gets a new token.

<a id="errors"></a>
### <span style="color:hsl(80,80%,50%)">6.2 Whose fault is an error?</span>

Passing on every PingOne error would mislead the caller. A `401` from PingOne means that *this service* has
a problem with its token. The caller would think that *they* have to log in. `ApiExceptionHandler` therefore
separates the two kinds:

<img src="images/tables/README/whose-fault-is-an-error.webp" width="700" alt="Table: Whose fault is an error? (The request was wrong: wrong code, unknown user, too many attempts, PingOne refuses this service, issues no token, or has a fault itself, PingOne doesn't answer, or can't be reached)">

<details><summary>Table as text (to search, copy and use the links)</summary>

<!-- title: Whose fault is an error? -->
| What happened | The caller gets |
|---|---|
| The request was wrong: wrong code, unknown user, too many attempts | PingOne's own status and text (`400`, `404`, `429`, …) |
| PingOne refuses this service, issues no token, or has a fault itself | `502`, with the details only in the log |
| PingOne doesn't answer, or can't be reached | `504`, after 5 seconds without a connection or 30 seconds without an answer |

</details>

---

<a id="pingone-setup"></a>
## <span style="color:hsl(331,80%,58%)">7. 🔑 <a name="h-07-set-it-up-and-run-it"><img src="images/icons/heading/README/07-set-it-up-and-run-it.svg" height="36" align="middle" alt="Set it up and run it"></a></span>

The service uses Spring Boot 4.1 (as of 2026). You need JDK 27 and a PingOne account (there are free trials). In the PingOne console (as of 2026):

1. Create an **environment** and copy its ID.
2. **Applications → Add Application → Worker.** Copy the client ID and the client secret.
3. Give the worker the role **Identity Data Admin**, for the devices, and the permission
   `mfa:authenticate:device`, for the checks. Nothing more: whoever gets hold of this secret has the same
   rights.
4. **Identities → Users**: add a test user and copy the user ID.
5. **Experiences → MFA → Policies**: allow at least one device type.

The values go into environment variables, never into a file in Git:

```bash
export PING_ENVIRONMENT_ID=your-environment-id
export PING_WORKER_CLIENT_ID=your-worker-client-id
export PING_WORKER_CLIENT_SECRET=your-worker-client-secret

# only if your environment isn't in North America; for Europe, for example:
export PING_AUTH_BASE_URL=https://auth.pingone.eu
export PING_API_BASE_URL=https://api.pingone.eu

./mvnw spring-boot:run
```

The other regions end in `.asia` (Asia-Pacific) and `.ca` (Canada). The service sends its secret to this
address, so it accepts only these four endings, with HTTPS. With anything else it doesn't start.

Now go through a check by hand:

```bash
API=http://localhost:8090/api/mfa
JSON='Content-Type: application/json'

# 1. pair a phone number
curl -s $API/users/$USER_ID/devices -H "$JSON" \
  -d '{"type": "SMS", "target": "+15125550000", "nickname": "My phone"}'

# 2. start a check: PingOne sends the code. Copy the id from the answer
curl -s -X POST $API/users/$USER_ID/authentications

# 3. send the code
curl -s $API/authentications/$AUTHENTICATION_ID/otp -H "$JSON" -d '{"otp": "123456"}'
```

<a id="logs-in-splunk"></a>
### <span style="color:hsl(100,80%,45%)">Logs in Splunk</span>

The application writes its log to the console as text, and as JSON to `logs/learning-ping-mfa.log`. Splunk can collect this file and make it searchable. The code doesn't know about Splunk.

Splunk starts only when you accept its [General Terms](https://www.splunk.com/en_us/legal/splunk-general-terms.html). If you do, copy `.env.example` to `.env` and remove the `#` before the two settings. Then:

```bash
docker compose up -d splunk        # the first start takes a minute or two
docker compose rm -sfv splunk      # stop it and delete what it has collected
```

Open http://localhost:8000 (`admin` / `observability`), choose "Search & Reporting" and search for `index=services`. `index=services level=ERROR` shows only the errors.

Splunk reads the folder `logs` of this repo. Start the application in the main folder of the repo, or set `LOG_DIR`. All `learning-*` projects use port 8000 for Splunk, so run it for one project at a time. [learning-observability](https://github.com/himnay/learning-observability#9-logs-in-splunk) explains how it works, and how it is done in production.

---

<a id="rest-api"></a>
## <span style="color:hsl(240,80%,58%)">8. 📡 <a name="h-08-rest-api-and-tests"><img src="images/icons/heading/README/08-rest-api-and-tests.svg" height="36" align="middle" alt="REST API and tests"></a></span>

All addresses start with `/api/mfa`. Swagger UI is at `http://localhost:8090/swagger-ui.html`.

<img src="images/tables/README/rest-api-and-tests.webp" width="700" alt="Table: REST API and tests (POST /users/{userId}/devices, GET /users/{userId}/devices, POST /users/{userId}/authentications, POST /authentications/{id}/otp)">

<details><summary>Table as text (to search, copy and use the links)</summary>

<!-- title: REST API and tests -->
| Request | Body | What it does |
|---|---|---|
| `POST /users/{userId}/devices` | `type` (`SMS`, `VOICE`, `EMAIL`, `TOTP`), `target`, `nickname` | Pairs a device. `201` |
| `GET /users/{userId}/devices` | | Lists the user's devices |
| `POST /users/{userId}/authentications` | | Starts a check. `201` |
| `POST /authentications/{id}/otp` | `otp`, 6 to 10 digits | Checks the code |

</details>

`./mvnw test` needs no PingOne account, and no test contacts PingOne. The settings in `src/test/resources`
replace its addresses with a closed port on localhost:

<img src="images/tables/README/test-what-it-covers.webp" width="700" alt="Table: Test, What it covers (PingOneMfaClientTest, PingMfaControllerTest, WorkerTokenTest, PingOnePropertiesTest, LearningPingMfaApplicationTests)">

<details><summary>Table as text (to search, copy and use the links)</summary>

| Test | What it covers |
|---|---|
| `PingOneMfaClientTest` | The requests look exactly as PingOne expects them: address, content type and body |
| `PingMfaControllerTest` | Our own API and the translation of errors |
| `WorkerTokenTest` | The whole service against a fake PingOne on localhost: getting a token, reusing it, replacing a revoked one, being refused one |
| `PingOnePropertiesTest` | Only PingOne's own addresses are accepted |
| `LearningPingMfaApplicationTests` | The application starts |

</details>

---

<a id="security-notes"></a>
## <span style="color:hsl(0,80%,58%)">9. 🔒 <a name="h-09-security-notes"><img src="images/icons/heading/README/09-security-notes.svg" height="36" align="middle" alt="Security notes"></a></span>

- **The endpoints are open, on purpose.** `SecurityConfig` allows every request, because Spring Boot would
  otherwise put a browser login in front, which makes no sense here. As it is, anyone who reaches the
  service can pair their own phone with any user. In a real system only your app may call it, with its own
  token or certificate.
- **The user ID comes from the address.** For a service that only your app can call, that's fine. If end
  users call it directly, take the ID from their login instead.
- **IDs can't lead somewhere else.** An ID such as `../../users` is encoded and stays one part of the
  address. Without that, a caller could reach other PingOne endpoints with the worker's rights.
- **Text messages are the weakest device type.** They can be redirected by taking over the phone number.
  Any code that a user types can also be typed into a fake login page. Only passkeys and security keys prevent that.

---

<a id="references"></a>
## <span style="color:hsl(170,80%,58%)">10. 📚 <a name="h-10-further-reading"><img src="images/icons/heading/README/10-further-reading.svg" height="36" align="middle" alt="Further reading"></a></span>

- [PingOne Platform API: introduction](https://developer.pingidentity.com/pingone-api/introduction.html)
- [Create a test environment and get a token](https://developer.pingidentity.com/pingone-api/getting-started/create-a-test-environment/step-1-get-access-token.html)
- [MFA device authentications](https://developer.pingidentity.com/pingone-api/mfa/mfa-authentication/mfa-device-authentications.html): the status values and the code check
- [Start a device authentication](https://developer.pingidentity.com/pingone-api/mfa/mfa-authentication/mfa-device-authentications/initialize-device-authentication.html): request and answer

[OAuth2ClientHttpRequestInterceptor]: https://github.com/spring-projects/spring-security/blob/7.1.2/oauth2/oauth2-client/src/main/java/org/springframework/security/oauth2/client/web/client/OAuth2ClientHttpRequestInterceptor.java
[RestClient]: https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-web/src/main/java/org/springframework/web/client/RestClient.java
