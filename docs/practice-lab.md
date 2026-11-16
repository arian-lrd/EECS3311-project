# Harbor Desk practice website

Harbor Desk is a fictional customer portal for testing HuntAssist and practising with Burp. It has working pages, two customer accounts, deliberately vulnerable routes, and protected comparison routes. All accounts, messages, invoices, products, and documents are synthetic.

## Start the website

From the HuntAssist directory, after building the application:

```sh
java -jar target/huntassist.jar lab serve
```

Leave that terminal running and open [Harbor Desk](http://127.0.0.1:8787/practice/). The lab listens on this computer's loopback interface. Keep it local; these flaws are intentional.

The [in-app lab guide](http://127.0.0.1:8787/practice/guide) lists challenges and has the reset button. A machine-readable challenge list is available at `/practice/manifest.json`. The older small fixtures remain available at `/fixtures`.

## Use it with HuntAssist

Run the HuntAssist application separately, using the [README setup](../README.md), and select a workspace whose included hosts contain `127.0.0.1`.

In the conversational terminal, a useful first request is:

```text
Test http://127.0.0.1:8787/practice/search for XSS
```

In the GUI, open **Test a page**, paste the same URL into **Quick XSS scan**, and select **Scan this site for XSS**. Try `/practice/xss` as a broader starting page, then test individual pages to examine specific contexts. The crawl is bounded; starting at the hub does not guarantee every challenge is visited or tested.

HuntAssist automates the site's reflected, attribute, script-string, textarea, linked-fragment, classic POST, and simple stored-content checks. `/practice/dynamic` exercises discovery of an API-rendered form. The community board is tested by submitting a canary and verifying execution on a separate GET page load. Start from `/practice/`; no parameter names or parser contexts are required. Reset the board after testing to remove canary entries. More complex multi-step storage, interaction-dependent DOM flows, and AJAX submissions still need separate work.

IDOR, mass assignment, CSRF, SQL injection, and path traversal are ready for manual or Burp testing and future HuntAssist modules. Creating these lab routes does not add automatic detection for those families. Compare observed evidence against the expected behavior below; a reflected marker alone is not proof of XSS, and a scan without a finding is not proof that a challenge is fixed.

## Test accounts

Sign in at [the login page](http://127.0.0.1:8787/practice/login). Both accounts use a second verification step; no email or SMS is sent.

| Customer | Username | Password | Verification code | Own invoice |
| --- | --- | --- | --- | --- |
| Alice Chen | `alice` | `lab-alice` | `123456` | `1001` |
| Bob Rivera | `bob` | `lab-bob` | `123456` | `1002` |

Use separate browser profiles or cookie jars to compare the two users. The account page contains forms and links for invoice updates, profile settings, and digest preferences. Account APIs require a signed-in session; the XSS pages, catalog, and document library do not.

## XSS exercises and controls

All paths below are relative to `http://127.0.0.1:8787`.

| Page | Input and intended behavior | Comparison |
| --- | --- | --- |
| `/practice/search` | GET `q` is inserted into HTML without encoding. | `/practice/safe/search` renders `q` as text. |
| `/practice/filter` | GET `q` enters a double-quoted input `value` attribute. | The safe search demonstrates encoded output, but is not an attribute-specific twin. |
| `/practice/preview` | GET `q` enters a single-quoted JavaScript string. | Compare parser contexts; HTML-only input is not sufficient for every context. |
| `/practice/textarea` | GET `q` is placed inside a textarea without encoding. | Closing the textarea changes the parsing context. |
| `/practice/live` | The decoded URL fragment is inserted with `innerHTML`. | `/practice/safe/live` uses `textContent`. |
| `/practice/post-search` | POST `searchQuery` is reflected in the immediate response. The form supplies hidden `csrfToken=practice-csrf-token`. | The token is required, but does not prevent output injection. |
| `/practice/board` | POST `message` stores content that later visitors receive as HTML. | `/practice/safe/board` displays the same stored messages as text. |
| `/practice/csp` | GET `q` is reflected as HTML, but the response sets `script-src 'none'`. | This is a script-execution control, not an output-encoding fix; HTML injection remains. |
| `/practice/dynamic` | A GET to `/practice/api/search-form` loads a search form into the page. It submits `q` to `/practice/search`. | This tests rendered-page discovery, not a separate vulnerability family. |

For a simple local check, enter `<img src=x onerror=alert('lab')>` into the ordinary search. The vulnerable page should show an alert; the safe search should display the literal characters. The same payload can be posted to the community board and verified in a second browser. The safe board should show it as text. Reset the lab afterwards to remove the stored message.

The attribute, JavaScript-string, textarea, and fragment fixtures intentionally require context-appropriate tests. A payload that executes on one fixture may merely appear as text on another.

## Business-logic and injection exercises

The APIs below accept URL-encoded form bodies for POST requests. Capture a normal form submission in Burp, send it to Repeater, and modify the indicated field while keeping the correct account's session cookie.

| Family | Vulnerable route and exercise | Protected comparison and expected outcome |
| --- | --- | --- |
| Read IDOR | As Alice, GET `/practice/api/invoices?id=1002`. It returns Bob's invoice with status 200. | GET `/practice/api/safe/invoices?id=1002` returns 403 for Alice. Her own `1001` remains accessible. |
| Write IDOR | As Alice, POST `/practice/api/invoices/update` with `id=1002&note=Changed+by+Alice`. Bob's note changes. | POST `/practice/api/safe/invoices/update` with the same body returns 403 and does not change Bob's invoice. |
| Mass assignment | POST `/practice/api/profile` with `displayName=Alice&role=admin`. The returned role becomes `admin` and `canViewDemoAdminPanel` becomes `true`. | `/practice/api/safe/profile` rejects an attempted `role` change with 400; an ordinary `displayName` update is allowed. This is a synthetic privilege flag, not access to a real administration system. |
| CSRF | POST `/practice/api/preferences` with `digest=off` while a session is present. It accepts the update without checking a token or Origin. | `/practice/api/safe/preferences` requires the session's `csrf` field and the exact Origin `http://127.0.0.1:8787`. Missing/wrong values receive 403. The protected form on the account page supplies the token. |
| SQL injection | In `/practice/catalog`, set `category` to `' OR 1=1 -- `. The vulnerable query returns the synthetic unpublished **Unreleased prototype** as well as published products. Normal categories are `stationery` and `accessories`. | `/practice/safe/catalog` binds `category` as data, so that same input returns no products. The isolated database reader has SELECT permission only; semicolons are rejected. |
| Path traversal | GET `/practice/download?name=../private/payroll.txt`. It returns the synthetic private payroll document. | `/practice/safe/download?name=../private/payroll.txt` returns 403. Both routes can serve `name=welcome.txt`. These are entries in a virtual map, not files from your computer. |

For the CSRF exercise, the session cookie uses `SameSite=Lax`. A form hosted on another `127.0.0.1` port is cross-origin but same-site, which allows a browser demonstration of the missing checks. A POST from an unrelated site normally does not carry that cookie, so it is not an equivalent demonstration. Burp can test the server's missing checks directly. The protected route matches the origin of the current lab address, including its port; `localhost` also works when used consistently.

The protected routes address the specific flaw listed; they are comparison fixtures rather than a claim that the whole practice application is production-safe. For state-changing comparisons, reset between runs or inspect the record before and after: a protected route does not undo a change already made through its vulnerable counterpart.

## Reset and repeat

Open [Lab guide](http://127.0.0.1:8787/practice/guide) and select **Reset lab data**. This resets board messages, invoices, account profiles and roles, preferences, sessions, and catalog rows. Sign in again afterwards. The form carries a fresh reset token; use the page instead of replaying an old reset request.

Stopping the lab with **Ctrl+C** and launching it again also creates a fresh instance. Changes live in memory and are not retained across restarts. The stored board is bounded to 40 messages of at most 4,000 characters each.

Resetting this website does not remove HuntAssist's separate scan evidence or bug-type memory. Those belong to the HuntAssist store selected when you started the workbench.
