# MongoTBrowserLitePoC

[Open the working demo](https://luketn.github.io/MongoTBrowserLitePoC/) · [Download Lite.jar](https://luketn.github.io/MongoTBrowserLitePoC/Lite.jar) · [Runtime notices](NOTICE.md)

Run Apache Lucene 9.11.1 in Chrome using JavaBox’s WebAssembly port of OpenJDK 21 Zero. The browser loads the JVM and a fixed Java application. Lucene builds an in-memory index, scores queries and explains hits. This standalone experiment uses 12 fictional venues. There is no Atlas connection or server-side search.

1. Open the demo in a standalone Chrome tab. Allow one automatic reload for cross-origin isolation and roughly 54 MB of first-load assets.
2. Expand Lantern House to inspect the source and Lucene score explanation.
3. Apply revision 2. The original query for maritime loses its match. Search celestial to find the same document. The live count stays at 12.
4. Try museum with the Free and Step-free filters. Explore the query and index editors or paste a small JSON array under Collection. Each record needs a stable _id. Refresh clears the tab’s data.

## Build Lite.jar

Use a JDK 21 or newer with Bash, curl, unzip and shasum. From the repository root run:

~~~sh
bash build.sh
~~~

The script checks pinned SHA-256 hashes for Lucene core and BSON, using the local Maven cache or Maven Central. It compiles [Engine](lite/Engine.java), [Mapping](lite/Mapping.java) and [Queries](lite/Queries.java) with Java 21 bytecode, packages build/Lite.jar and runs [regression checks](tests/Checks.java). The JAR contains its dependencies. It is a browser worker application with a JavaBox command protocol, not a desktop GUI. [Launch.java](web/Launch.java) is separately compiled by JavaBox inside the browser.

## Run the static site

After building the JAR, use Python 3.10+ to stage the pinned JavaBox assets and serve the site:

~~~sh
python3 scripts/site.py
python3 -m http.server 8010 --bind 127.0.0.1 --directory site
~~~

Open http://127.0.0.1:8010/ in Chrome. The service worker is scoped to this project. It adds COOP and COEP response headers for navigation and workers, and sets the WASM media type. It does not cache the dataset. GitHub Actions repeats these steps on main and deploys only the staged site. The site builder also accepts a local JavaBox asset directory as its first argument. Remove generated build and site directories when no longer needed.

## Data flow and scope

The browser writes a JSON request to /tmp/request inside the virtual filesystem. A single JVM reads commands from stdin and returns framed base64 JSON on stdout. A definition opens an index, documents upsert by BSON ID, and query reads the refreshed Lucene reader. The engine accepts typed Extended JSON documents or base64 BSON. The UI uses typed JSON. Keep integers above JavaScript’s safe range wrapped as Extended JSON when entering data.

Supported queries include text, phrase, exists, equals, numeric or date range and compound. Strings need a token mapping for exact equality. The default analyzer is lucene.standard. This is a subset of MongoDB Search conventions. It does not implement full mongot compatibility, vector search or server replication. Results show the top ten hits. The JavaBox interpreter can be slow to start and may log background thread or vector optimization warnings. Use a current browser with service workers enabled.
