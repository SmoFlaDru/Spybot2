# Changelog

Notable changes to Spybot, newest first. Every pull request adds one bullet at the top
of this list (CI enforces this). Keep each bullet on a single line.

Nothing else goes in this file - no headings, versions, dates or commit hashes. At build
time the changelog page groups these bullets by the master commit that added them, using
git: each group shows the commit's short hash and date, and its tag if the commit has one.
So a release is simply a tag on master.

- Logins now last six months, and the profile page lists your sessions with their approximate location and lets you sign out any of the others.
- Security hardening: login links expire after an hour and work once, sessions are stored in the database, and several session, recorder, Steam and chart issues are fixed.
- Updated the web server (Tomcat), and Java dependencies are now reported to GitHub so that security advisories show up.
- CI actions are pinned to commits, with fewer token permissions and quieter deploy logs.
- While a new version is being deployed, visitors now see a "Spybot is being deployed" page that reloads itself, instead of "404 page not found".
- Fixed the page-to-page slide and nav underline transitions often not showing in Firefox: it revealed the new page while the body was still parsing, so the transition names were missing; the layout now blocks the first render on the page content with `rel=expect`.
- New channel page (/channels): popularity rank, most frequent users, monthly activity, a weekday-by-hour heatmap, peak concurrency, current occupants and related channels; channels in the live view and the home page tree map link to it.
- Page transitions no longer scroll the outgoing page to the top while it slides away: it keeps its scroll position and only moves horizontally.
- Hall of fame streaks now count days spent only in AFK channels, and the hall of fame and user page share one streak query.
- CI: pre-pull the Testcontainers Postgres image while the build compiles and run the spybot-web test classes in two forks to shorten the Build & test job
- Upgraded to Spring Boot 4.2.0; the passkey integration test now signs assertions with an increasing counter like a real authenticator, which the stricter counter check requires
- Login page: replace the unusable passkey text field with a "Sign in with passkey" button that opens the passkey prompt, explain why passkeys are used, and show a message when it fails; the prod-to-local DB copy scripts now keep passkeys registered locally.
- Fixed the charts after the ApexCharts 8 and Tabler 1.7 upgrades: the home page activity chart's idle bars turned silver instead of red, because ApexCharts misread Tabler's new color-mix() colors, and the trend widget's graph could go missing; chart colors are now resolved to plain rgb() values in one shared helper
- The web image now ships curl so the Compose healthcheck is a plain `curl -f` against the actuator health endpoint instead of a hand-written HTTP request over bash's /dev/tcp
- Fix the timeline and user heatmap card backgrounds ending halfway behind the chart on newer ApexCharts
- The production recorder now joins a shared ts-net Docker network and can reach TeamSpeak by name (set TS_IP=teamspeak) instead of through the host's old bridge address 172.18.0.1
- Production logs are no longer flooded with Spring Security TRACE output (about a thousand lines a minute): the web app now logs at INFO and above, and the production containers' Docker logs are capped at 3 files of 10 MB each so they can no longer fill the disk
- The changelog page now shows commit hashes with a leading # that lights up when hovered, and a line at the top saying how long ago the running build was made and from which git branch
- Added scripts/docker-build.sh so the Docker images also build from a git worktree (the Dockerfile now takes its git metadata from a named "gitdir" build context that defaults to the repository's .git)
- Production now deploys through Dokploy: the deploy workflows call the Dokploy API instead of copying files over SSH with a password, the production stack lives in infrastructure/docker-compose.dokploy.yml (no local Caddy, no published ports), and the local docker-compose.yml and override are replaced by a single docker-compose.local.yml selected with COMPOSE_FILE in your .env
- The home page's recent activity chart now picks its day labels from the width each bar actually gets (a date under every bar, weekday initial over day number on phones, or thinned dates), re-rendering when the chart resizes, and the chart cards are tighter on phones, with the dead space under the time of day histogram removed
- Linking a Steam account now explains problems in the dialog (a malformed Steam ID, a missing or too long account name, Steam being unreachable) instead of showing a raw server error page, and a 20-digit ID no longer crashes the request
- The home page's recent activity chart labels every day on the 7-day view and about ten evenly spaced days on longer ranges (with a tick under every bar), and shows days without activity as empty bars
- Upgraded htmx from 2 to 4 (requests now use fetch, attribute inheritance is explicit, events are renamed), updating the modal, Steam ID, passkey and activity-chart interactions to match
- Upgraded ApexCharts from 3 to 7 using its modular build (only the chart types Spybot draws), keeping the charts looking as before apart from the home page activity chart, whose date labels now read "27 Sep" instead of "27."
- The browser's title bar and toolbar (Safari, and Chrome on Android) now take the color of the selected theme when a page loads instead of staying bright in dark mode; switching the theme on a page already open still needs a reload to update it in Safari
- Switching the theme from the theme button now plays a circular reveal that grows out of the button (in browsers that support view transitions and when reduced motion is not requested)
- Capped the "no data for this time range" illustration on the timeline page at a sensible width and centered it, instead of letting it stretch across a wide desktop window
- Navigating between the top-bar tabs now animates in browsers that support view transitions (Safari 18.2+, Chrome): the blue underline slides to the new tab and the page slides out and in; other browsers navigate as before
- Added scripts/copy_prod_db_to_lima.sh, which copies the production database into the Docker Postgres inside the spybot-dev Lima VM from the Mac
- Logging in from a protected page (a user page opened from the Hall of Fame, say) now returns to that page afterwards instead of the home or profile page, for both passkey and TeamSpeak logins
- Made the Docker image builds on CI reuse cached Gradle dependencies between runs instead of re-downloading them on every push, so deploys reach the server faster
- Gave the production database the column defaults the migrations declare, so an insert can no longer pass the tests and fail in production
- Fixed the admin TeamSpeak user list crashing because most identities have no recorded client id
- Replaced a Gradle configuration DSL deprecated in Gradle 9.6 in the build scripts
- Moved the frontend build to Rollup 4 (with rollup-plugin-import-css 4) and dropped the unused @rollup/plugin-commonjs
- Updated JTE to 3.2.4, with the Gradle plugin now taking its version from the same jteVersion property as the runtime
- Upgraded to Spring Boot 4.1.1 for real (the earlier bump only moved the Gradle plugin) and made the dependency BOM and jOOQ follow the plugin version, so they can't drift apart again; brings Spring Security 7.1 and jOOQ 3.21
- Fixed a passkey login with a deleted or unknown passkey answering 500 instead of 401, which also kept the browser from forgetting that passkey
- Upgraded Kotlin from 2.2.21 to 2.4.20, and made the Spring Boot BOM follow the Kotlin plugin's version so the two can't drift apart
- Stopped pinning webauthn4j separately; it now always matches the version Spring Security is built against, so a lone bump can no longer break passkey login
- Updated frontend build dependencies (rollup 3.30.0, minimatch 5.1.9, picomatch 2.3.2), replacing three stale Dependabot PRs
- Eingangsbereich now counts as an AFK channel everywhere (activity chart, user pages, live view markers, widget, records), and the widget no longer lists people in "bei Bedarf anstupsen" as active
- Removed eleven sessions between 2016 and 2022 that the recorder had left running for up to five days or that were spent parked overnight; they inflated the total time of the users involved
- Added records to the hall of fame: longest streak, longest session, best week, most users online at once and busiest day, plus the current streaks, and each user page now shows that user's longest session and best week
- Fixed three regressions from the Tabler 1.5 update: missing gap between channel icons and names in the live view, unreadable chart axis labels in dark mode, and the recent activity chart growing taller every time its time span was changed
- Updated htmx to 2.0 and minified the frontend bundle, which makes it smaller than before despite the new version
- Updated the passkey browser library to SimpleWebAuthn 14 and switched the passkey-manager sync to its sendSignal helper
- CI now also builds the frontend bundle on every pull request, as a separate check next to the Kotlin build, so a broken rollup build or dependency bump is caught before it reaches the Docker image
- Passkeys now carry the account name as their username in password managers instead of the numeric user id; already registered passkeys are relabelled on the next profile visit in browsers that support the Signal API
- Removed the legacy Python/Django application together with its scripts, CI workflows and IDE config; the static assets it still provided now live in spybot-web
- Renamed the JTE templates to PascalCase so the generated template classes and their call sites no longer mix snake_case and camelCase (#228)
- Offered to add a passkey right after a TeamSpeak login, and kept the browser's passkey manager in sync when passkeys are deleted or an account is renamed (WebAuthn Signal API)
- Fixed browsers keeping a day-old copy of the site's scripts and styles after a deploy, which broke passkey registration right after the passkey rework
- Polished the passkey list on the profile page: provider icon and synced/device-bound badge, relative timestamps, inline rename, and updates without a page reload
- Moved passkeys to Spring Security's WebAuthn support: existing passkeys were removed and need to be re-added, and passkeys now survive merging two accounts (#218)
- Split the single query service into per-domain services (recorder, statistics, passkeys, admin, ...) so each consumer depends only on what it uses
- Pages are rendered by calling the generated JTE templates directly with compile-checked parameters instead of Spring MVC models and view names
- Multi-statement writes (session start/close, channel moves, identity creation, weekly awards) are now atomic, and the hall of fame loads with one query instead of 26
- Reads of NOT NULL columns now fail loudly instead of silently defaulting to 0, "" or now(); query results map onto DTOs by constructor, checked at compile time
- Made changelog rows link to their commit on GitHub, with a hover highlight and relative timestamps instead of a repeated hash (#217)
- Fixed passkey registration and login failing in production with a generic error because the origin was reconstructed from proxy headers that report http
- Fixed the weekly awards job crashing on the production database because awards, news events and queued messages were inserted without a date
- Added Silicon Valley personalities (Sam Altman, Mark Zuckerberg, Tim Cook, …) and US politicians (Donald Trump, Bernie Sanders, Joe Biden, …) to the name generator (#214)
- Added "baits" to the name generator's Counter-Strike terms so "Bill Baits" can be generated, and removed "bomb" (#213)
- Required a changelog entry on every pull request via a CI check, and grouped the changelog page by the master commit that added each entry (#209)
- Added a Steam name generator page that puns famous people's names with Counter-Strike terms, matched by pronunciation rather than spelling (#208)
- Attached the Sentry OpenTelemetry agent for per-operation tracing spans, including individual SQL queries (#207)
- Enabled Sentry's Logs product so application logs are forwarded to Sentry, not only error events (#206)
- Fixed Sentry crashing both apps at startup on Spring Boot 4 by switching to the Spring Boot 4 Sentry module (#205)
- Fixed TeamSpeak channel ordering to follow the server's real sibling order instead of sorting channel_order as a plain number (#204)
- Fixed Flyway migrations not running at all on Spring Boot 4 (#204)
- Added Sentry.io error and log reporting to spybot-web and spybot-recorder (#203)
- Sped up Docker image CI by building natively on an arm64 runner with GitHub Actions layer caching (#202)
- Polished the user page statistics card, replaced the navbar theme toggle with a Light/Dark/System picker, fixed nav icons hidden at tablet widths, and added a users-this-week/today tile to the home page (#201)
- Fixed the recorder's clientlist query missing the dash on its -uid flag, which made every recorder restart drop still-connected users from the live view (#200)
- Fixed racing deploys so a newer commit on master can no longer be overwritten by an older, slower build (#199)
- Fixed the recorder reconnecting every ~5 minutes by sending a periodic keepalive, and a stale-session cleanup that could drop a still-connected user from the live view (#198)
- Let browsers cache static assets for a day instead of refetching icons, scripts and styles on every page load (#197)
- Fixed the recorder using the wrong jOOQ SQL dialect, which broke channel sync on every connection attempt (#196)
- Fixed the Caddyfile bind mount on deploy and removed orphaned containers left over from the pre-rewrite stack (#195)
- Published both the spybot-web and spybot-recorder Docker images to GHCR and made deploys pull the exact commit's images instead of building on the server (#193, #194)
- Rewrote Spybot on Spring Boot + Kotlin (spybot-core, spybot-web, spybot-recorder), alongside the existing Django app
- Added the admin interface (dashboard, merged users, TS users, news events, merge users)
- Fixed TeamSpeak channel/username display so escaped ServerQuery characters render correctly
- Fixed the recorder hanging on TS3's "\n\r" line terminator, with exponential backoff on reconnect failures
- Added Steam ID validation and a linked-account modal to the profile page
- Last release of the original Python/Django Spybot, before the Spring Boot + Kotlin rewrite began
