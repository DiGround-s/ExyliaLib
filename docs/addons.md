# Add-ons

Paid content for one plugin (maps, configurations), bought apart and downloaded with the plugin's own license. There is no second key and nothing to copy to the server.

Since 1.814.0. Package `net.exylia.lib.addon`.

```java
Addons.download(plugin, loader.getLoaderSettings().getLicenseKey())
        .thenAccept(fresh -> packs.installNew());      // see Map packs: archives("addons")
```

- Exylia Customer is asked which add-ons the license owns. Each one missing from `plugins/<Plugin>/addons/`, or with other content, is downloaded through a link that lasts minutes, checked against its SHA-256 and moved into place as `<slug>.zip`. The rest costs one small request per start.
- The future completes with what was downloaded **now**; it never fails. No internet, no license or our server down is one console line, and every zip already there keeps working.
- It only brings the zip. What is done with it is the plugin's: [Map packs](map-packs.md) reads it in place. Once installed, everything is the customer's to edit, and deleting the zip changes nothing.
- A server with no internet: the customer downloads the zip from their license's page and puts it in `addons/` by hand.
- `-Dexylia.addons.url=http://host:port` points it at another Customer, for tests.

Runs off the server threads. The server's side is `docs/addons.md` in Exylia-Customer.

`src/main/java/net/exylia/lib/addon/`; `AddonsTest` covers the download, the hash and the failures against a local HTTP server.
