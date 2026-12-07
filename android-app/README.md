# Bill Native Android App

This Android Studio project is located inside the `Bill` project at `android-app/`.
It is a standalone native app with no WebView or server connection. Its screens follow the
web app's branding and sales flows, with native layouts adapted for a phone.

The app includes first-run account setup and sign-in, bill/challan and quotation numbering,
saved-document lists with search and date filters, summary cards, customer autocomplete,
create/edit/delete, item units and live totals, discounts on bills, amount-in-words,
document previews, a slide-out navigation drawer with bill/quotation shortcuts, back
navigation, A4 PDF downloads, and Android printing. The printable preview and PDF
share the same renderer and include the company header, watermark, signature, totals, and
contact footer.

Android data is held in its own on-device SQLite database and does not sync with the PHP
web app's database.

Open the `android-app` directory in Android Studio and build the `app` configuration.
The [screen mockup](preview-mockup.svg) shows the native setup, sign-in, bills,
quotations, editor, and A4 preview screens.

## Build an APK with GitHub Actions

1. Push this project, including the `.github/workflows/android-apk.yml` workflow, to a GitHub repository.
2. On GitHub, open the repository's **Actions** tab and select **Build Android APK**.
3. Choose **Run workflow** to start a build manually. The workflow also runs on every push.
4. Open the completed workflow run and download the **Bill-debug-apk** artifact.
5. Unzip the artifact to get `app-debug.apk`, then install it on an Android device.

This workflow creates a debug APK for testing. A release APK for distribution requires a signing key and a separate signing configuration.
