# Watch Face Push APKs

Validated Watch Face Format APKs, one per face in the stock Create
Watch Face (rwf) inventory, plus `tokens.json` mapping each APK file
name to the token produced for it by the official Watch Face Push
validator (`validator-push-cli`, run with
`--package_name=com.vayunmathur.watch`).

These APKs are not installed standalone. Their packages are
`com.vayunmathur.watch.watchfacepush.<name>` and the Watch app
(`:watch:wear`) pushes them on-device through the Watch Face Push
API; the whole directory is bundled into the Watch app as assets.

Rebuild: build each `:watch-faces-*:assembleDev`, validate the APK,
then copy it here under the name from
`service/WatchFacePushCatalogue.kt` in `:watch:wear` and record the
printed token in `tokens.json`. Tokens bind to exact APK bytes and
do not expire; any rebuilt APK needs a fresh token.
