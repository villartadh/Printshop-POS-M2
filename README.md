# Printshop POS M2

Printshop POS M2 is a point-of-sale and shop-management app for printing, photocopying, photo and ID services, and other made-to-order jobs. It helps owners and cashiers quote work, record payments, track materials, and see which jobs still need to be finished or collected.

> **Status: sample-data preview.** The current Windows and Android previews are built from [`develop`](https://github.com/villartadh/Printshop-POS-M2/tree/develop). This branch preserves the older baseline. The preview is not for live shop transactions or BIR tax receipts. Physical device and printer acceptance is still open, and full Windows–Android sync is deferred.

## What you can do

| Workflow | What the current preview helps you do |
| --- | --- |
| Set up services | Set prices for print jobs, including paper sizes such as A4, Short, Long and A3 where configured. On Windows/web, set separate black-and-white and color rates, quantity tiers, and link multiple consumables to a service. |
| Run the counter | Ring up a sale, calculate change, hold an order, convert a quote to a sale, record cash or credit, and find or reprint a receipt. |
| Track inventory | Record stock changes and deduct linked consumables when a sale is saved. Use low-stock and usage views on Windows/web to plan supplies. |
| Manage print jobs | Track work from quotation to production and pickup. See a job’s payment status and any remaining customer balance. |
| Review the day | Track cashier shifts, expenses, sales, and collections. Windows/web includes expanded reports and CSV exports. |
| Protect your work | Use local storage and create backups. Android provides encrypted backup tools; back up before replacing or uninstalling a test build. |

## Why use it?

- **Quote consistently:** keep service rates and quantity rules in one catalog instead of recomputing prices by hand.
- **See costs and stock together:** link paper, ink, and other materials to services and review what sells or runs low.
- **Follow the whole order:** see the quote, payment status, and production progress without keeping separate lists.
- **Work locally:** the standalone previews store their records on the device. Local work does not mean the devices automatically share a database.

## Where it runs

- **Windows 11 x64:** a portable desktop preview that opens in its own window. Keep the EXE and its bundled resources together.
- **Android:** a separate native preview APK with cashier and owner workflows. It does not yet have every Windows/web feature.
- **Web/PWA:** a browser-based option for a separately configured local POS server. A PWA is not the native Android APK.

## Get started

1. Use the verified preview package provided for testing. On Windows, extract the whole ZIP before launching the EXE. On Android, use a spare device or test profile.
2. Create your test administrator, then add a sample service and material. Record a sample sale and check the change, inventory deduction, and receipt preview.
3. Read the [operator guide](https://github.com/villartadh/Printshop-POS-M2/blob/develop/OPERATOR-GUIDE.md) for setup and backup. Report bugs with the build, device, steps, and expected result. Leave real customer and payment data out of bug reports.

## Project links

- [Progress and test evidence](https://github.com/villartadh/Printshop-POS-M2/issues/14)
- [Platform feature matrix](https://github.com/villartadh/Printshop-POS-M2/blob/develop/FEATURE-MATRIX.md)
- [Development and release history](DEVELOPMENT-HISTORY.md)
- [Developer handoff](https://github.com/villartadh/Printshop-POS-M2/blob/develop/HANDOFF-README.md)
