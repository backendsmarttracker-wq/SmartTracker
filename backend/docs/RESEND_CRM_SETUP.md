# Resend CRM Setup

The admin CRM mailbox sends branded email through Resend and stores sent and received conversations in PostgreSQL.

## Resend configuration

1. Verify the sending domain in Resend.
2. Configure a receiving domain or address in Resend.
3. Add a webhook pointing to `https://api.smarttracker.cloud/api/v1/webhooks/resend`.
4. Subscribe the webhook to `email.received`, `email.sent`, `email.delivered`, `email.bounced`, and `email.complained`.
5. Copy the webhook signing secret and API key into the production environment.

```env
RESEND_ENABLED=true
RESEND_API_KEY=<set-in-server-env>
RESEND_FROM_NAME=Smart Tracker
RESEND_FROM_EMAIL=support@smarttracker.cloud
RESEND_REPLY_TO=support@smarttracker.cloud
RESEND_WEBHOOK_SECRET=<set-in-server-env>
RESEND_BRAND_LOGO_URL=https://smarttracker.cloud/logo.png
RESEND_BRAND_WEBSITE_URL=https://smarttracker.cloud
```

Restart the backend after setting the variables. The mailbox is available to administrators at `/admin/crm`.
