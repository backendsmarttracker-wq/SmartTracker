create table crm_email_threads (
    id uuid primary key,
    contact_email varchar(320) not null,
    contact_name varchar(160),
    subject varchar(500) not null,
    status varchar(24) not null default 'OPEN',
    latest_message_at timestamptz not null default now(),
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now()
);

create index idx_crm_threads_latest on crm_email_threads(latest_message_at desc);
create index idx_crm_threads_contact on crm_email_threads(lower(contact_email));

create table crm_email_messages (
    id uuid primary key,
    thread_id uuid not null references crm_email_threads(id) on delete cascade,
    provider_email_id varchar(160) unique,
    direction varchar(16) not null,
    from_email varchar(320) not null,
    to_email varchar(320) not null,
    subject varchar(500) not null,
    text_body text,
    html_body text,
    delivery_status varchar(32) not null default 'QUEUED',
    sent_at timestamptz not null default now(),
    created_at timestamptz not null default now()
);

create index idx_crm_messages_thread_time on crm_email_messages(thread_id, sent_at);
