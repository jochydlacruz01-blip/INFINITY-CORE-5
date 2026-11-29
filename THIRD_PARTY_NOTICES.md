# Third-party notices

## FreeRDP Android code

INFINITY includes and adapts portions of the Android client source from the FreeRDP project.

- Upstream project: https://github.com/FreeRDP/FreeRDP
- Pinned upstream revision: `65bcca1913a28cbdd7eb913599f692bd2b707991`
- Upstream file paths and INFINITY counterparts:
  - `client/Android/Studio/freeRDPCore/src/main/java/com/freerdp/freerdpcore/services/SessionRequestHandlerActivity.java`
    → `freerdp-core/src/main/java/com/freerdp/freerdpcore/services/SessionRequestHandlerActivity.java`
  - `client/Android/Studio/freeRDPCore/src/main/java/com/freerdp/freerdpcore/presentation/HelpActivity.java`
    → `freerdp-core/src/main/java/com/freerdp/freerdpcore/presentation/HelpActivity.java`
  - `client/Android/Studio/freeRDPCore/src/main/java/com/freerdp/freerdpcore/application/GlobalApp.java`
    → `freerdp-core/src/main/kotlin/com/freerdp/freerdpcore/application/GlobalApp.kt` (Kotlin adaptation)

The upstream source files identify **Copyright 2013 Thincast Technologies GmbH**, author **Martin Fleisz**, and carry the **Mozilla Public License 2.0 (MPL-2.0)** notice. The INFINITY counterparts retain that attribution and identify the INFINITY adaptations. See the headers in each file.

The MPL-2.0 text is available from the Mozilla Foundation:
https://www.mozilla.org/en-US/MPL/2.0/

The FreeRDP repository root also contains its own project-level license. That project-level license does not replace the file-specific MPL-2.0 notices on the Android source files listed above. Review the exact license headers and upstream revision when redistributing these files or binaries containing them.

This notice documents source provenance; it is not legal advice and does not determine the licensing of other FreeRDP files or dependencies.
