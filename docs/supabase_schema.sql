-- StudyGem Supabase Schema (Personal single-user v1, Auth-ready)
-- Paste this entire file into: Supabase Dashboard → SQL Editor → New query → Run
--
-- Design notes:
-- - Every table includes `owner_id` (default 'personal') so you can later enable
--   Supabase Auth and migrate policies to `auth.uid()::text = owner_id`.
-- - Never commit your Supabase URL, anon key, or service_role key to GitHub.
-- - Enter only your Project URL + anon key in: StudyGem → Settings → Cloud Sync (Supabase).

-- ---------------------------------------------------------------------------
-- 1. Raw lossless snapshots of StudyGem JSON/prefs/audit files
-- ---------------------------------------------------------------------------
create table if not exists public.study_blobs (
    owner_id    text not null default 'personal',
    blob_key    text not null,
    payload     text not null,
    updated_at  timestamptz not null default now(),
    primary key (owner_id, blob_key)
);

-- ---------------------------------------------------------------------------
-- 2. Structured study tables (for SQL analytics, report cards & web dashboards)
-- ---------------------------------------------------------------------------
create table if not exists public.flashcards (
    owner_id         text not null default 'personal',
    id               text not null,
    deck             text not null default 'General',
    front            text not null,
    back             text not null,
    ease             double precision not null default 2.5,
    interval_days    integer not null default 0,
    reps             integer not null default 0,
    next_review_at   bigint not null default 0,
    last_reviewed_at bigint not null default 0,
    updated_at       timestamptz not null default now(),
    primary key (owner_id, id)
);

create table if not exists public.mistakes (
    owner_id     text not null default 'personal',
    id           text not null,
    question_id  text not null default '',
    subject      text not null default '',
    topic        text not null default '',
    question     text not null default '',
    chosen_text  text not null default '',
    correct_text text not null default '',
    explanation  text not null default '',
    reason_tag   text not null default 'Conceptual',
    timestamp_ms bigint not null default 0,
    resolved     boolean not null default false,
    updated_at   timestamptz not null default now(),
    primary key (owner_id, id)
);

create table if not exists public.quiz_attempts (
    owner_id         text not null default 'personal',
    id               text not null,
    subject          text not null default '',
    topic            text not null default '',
    total            integer not null default 0,
    correct          integer not null default 0,
    wrong            integer not null default 0,
    skipped          integer not null default 0,
    score            integer not null default 0,
    max_score        integer not null default 0,
    negative_marking boolean not null default true,
    timestamp_ms     bigint not null default 0,
    primary key (owner_id, id)
);

create table if not exists public.chapters (
    owner_id        text not null default 'personal',
    id              text not null,
    exam            text not null default '',
    subject         text not null default '',
    name            text not null default '',
    status          text not null default 'not_started',
    revision_count  integer not null default 0,
    last_studied_at bigint not null default 0,
    updated_at      timestamptz not null default now(),
    primary key (owner_id, id)
);

create table if not exists public.exam_records (
    owner_id         text not null default 'personal',
    id               text not null,
    title            text not null default '',
    subject          text not null default '',
    mode             text not null default 'ai_standard',
    duration_minutes integer not null default 0,
    score            integer not null default 0,
    max_score        integer not null default 0,
    correct          integer not null default 0,
    wrong            integer not null default 0,
    skipped          integer not null default 0,
    trust_score      integer not null default 100,
    student_excuse   text not null default '',
    ai_feedback      text not null default '',
    transcript       text not null default '',
    proctor_events   jsonb not null default '[]'::jsonb,
    completed_at_ms  bigint not null default 0,
    primary key (owner_id, id)
);

-- ---------------------------------------------------------------------------
-- 3. AI Tutor Conversations & Messages (with Postgres full-text search)
-- ---------------------------------------------------------------------------
create table if not exists public.conversations (
    owner_id       text not null default 'personal',
    id             text not null,
    title          text not null default 'New Chat',
    agent_kind     text not null default 'AGY',
    model_id       text not null default '',
    summary        text,
    workspace_uri  text not null default '',
    step_count     integer not null default 0,
    archived       boolean not null default false,
    created_at_ms  bigint not null default 0,
    updated_at_ms  bigint not null default 0,
    synced_at      timestamptz not null default now(),
    primary key (owner_id, id)
);

create table if not exists public.messages (
    owner_id        text not null default 'personal',
    id              text not null,
    conversation_id text not null,
    seq             integer not null default 0,
    role            text not null default 'USER',
    content         text not null default '',
    thought_text    text,
    model_id        text,
    tool_calls      jsonb not null default '[]'::jsonb,
    attachments     jsonb not null default '[]'::jsonb,
    created_at_ms   bigint not null default 0,
    tsv             tsvector generated always as (to_tsvector('english', coalesce(content, ''))) stored,
    primary key (owner_id, id),
    foreign key (owner_id, conversation_id) references public.conversations (owner_id, id) on delete cascade
);

create index if not exists idx_messages_tsv on public.messages using gin (tsv);
create index if not exists idx_messages_conv_seq on public.messages (owner_id, conversation_id, seq);

-- ---------------------------------------------------------------------------
-- 4. Archive PDFs / exported files metadata
-- ---------------------------------------------------------------------------
create table if not exists public.study_files (
    owner_id     text not null default 'personal',
    storage_path text not null,
    file_name    text not null,
    mime_type    text not null default 'application/pdf',
    size_bytes   bigint not null default 0,
    uploaded_at  timestamptz not null default now(),
    primary key (owner_id, storage_path)
);

-- ---------------------------------------------------------------------------
-- 5. Storage bucket for Report Card PDFs, Predicted Papers & OCR images
-- ---------------------------------------------------------------------------
insert into storage.buckets (id, name, public)
values ('studygem-files', 'studygem-files', false)
on conflict (id) do nothing;

-- ---------------------------------------------------------------------------
-- 6. Access policies (IMPORTANT: choose Option A or Option B)
-- ---------------------------------------------------------------------------
-- Option A (Quick personal setup WITHOUT Supabase Auth yet):
-- Disable RLS or use simple anon policies ONLY on a private project whose
-- anon key is stored strictly on your own phone (never posted publicly).
--
-- Uncomment the block below ONLY for personal non-Auth testing:
/*
alter table public.study_blobs   disable row level security;
alter table public.flashcards    disable row level security;
alter table public.mistakes      disable row level security;
alter table public.quiz_attempts disable row level security;
alter table public.chapters      disable row level security;
alter table public.exam_records  disable row level security;
alter table public.conversations disable row level security;
alter table public.messages      disable row level security;
alter table public.study_files   disable row level security;

create policy "studygem_personal_files_all" on storage.objects
    for all using (bucket_id = 'studygem-files')
    with check (bucket_id = 'studygem-files');
*/

-- Option B (Recommended once you add Supabase Auth later):
-- Enable RLS and lock every row & storage path to auth.uid()::text = owner_id.
/*
alter table public.study_blobs   enable row level security;
alter table public.flashcards    enable row level security;
alter table public.mistakes      enable row level security;
alter table public.quiz_attempts enable row level security;
alter table public.chapters      enable row level security;
alter table public.exam_records  enable row level security;
alter table public.conversations enable row level security;
alter table public.messages      enable row level security;
alter table public.study_files   enable row level security;

create policy "owner_study_blobs" on public.study_blobs for all using (auth.uid()::text = owner_id) with check (auth.uid()::text = owner_id);
create policy "owner_flashcards" on public.flashcards for all using (auth.uid()::text = owner_id) with check (auth.uid()::text = owner_id);
create policy "owner_mistakes" on public.mistakes for all using (auth.uid()::text = owner_id) with check (auth.uid()::text = owner_id);
create policy "owner_quiz_attempts" on public.quiz_attempts for all using (auth.uid()::text = owner_id) with check (auth.uid()::text = owner_id);
create policy "owner_chapters" on public.chapters for all using (auth.uid()::text = owner_id) with check (auth.uid()::text = owner_id);
create policy "owner_exam_records" on public.exam_records for all using (auth.uid()::text = owner_id) with check (auth.uid()::text = owner_id);
create policy "owner_conversations" on public.conversations for all using (auth.uid()::text = owner_id) with check (auth.uid()::text = owner_id);
create policy "owner_messages" on public.messages for all using (auth.uid()::text = owner_id) with check (auth.uid()::text = owner_id);
create policy "owner_study_files" on public.study_files for all using (auth.uid()::text = owner_id) with check (auth.uid()::text = owner_id);
*/

-- ---------------------------------------------------------------------------
-- 7. Parent / Mentor Dashboard Views (read-only analytics summaries)
-- ---------------------------------------------------------------------------
create or replace view public.v_study_summary as
select
    o.owner_id,
    coalesce(ex.total_exams, 0)         as total_exams,
    coalesce(ex.avg_accuracy, 0)        as avg_accuracy_pct,
    coalesce(ex.avg_trust_score, 100)   as avg_trust_score,
    coalesce(fc.total_flashcards, 0)    as total_flashcards,
    coalesce(mk.unresolved_mistakes, 0) as unresolved_mistakes,
    coalesce(ch.mastered_chapters, 0)   as mastered_chapters,
    coalesce(ch.total_chapters, 0)      as total_chapters,
    coalesce(cv.total_conversations, 0) as total_conversations,
    coalesce(ms.total_messages, 0)      as total_messages
from (
    select owner_id from public.study_blobs
    union select owner_id from public.exam_records
    union select owner_id from public.conversations
) o
left join (
    select owner_id,
           count(*) as total_exams,
           round(avg(case when (correct + wrong) > 0 then (correct * 100.0) / (correct + wrong) else 0 end), 1) as avg_accuracy,
           round(avg(trust_score), 1) as avg_trust_score
    from public.exam_records
    group by owner_id
) ex on ex.owner_id = o.owner_id
left join (
    select owner_id, count(*) as total_flashcards
    from public.flashcards
    group by owner_id
) fc on fc.owner_id = o.owner_id
left join (
    select owner_id, count(*) filter (where not resolved) as unresolved_mistakes
    from public.mistakes
    group by owner_id
) mk on mk.owner_id = o.owner_id
left join (
    select owner_id,
           count(*) filter (where status = 'mastered') as mastered_chapters,
           count(*) as total_chapters
    from public.chapters
    group by owner_id
) ch on ch.owner_id = o.owner_id
left join (
    select owner_id, count(*) as total_conversations
    from public.conversations
    group by owner_id
) cv on cv.owner_id = o.owner_id
left join (
    select owner_id, count(*) as total_messages
    from public.messages
    group by owner_id
) ms on ms.owner_id = o.owner_id;

create or replace view public.v_weak_chapters as
select
    owner_id,
    subject,
    topic,
    count(*) as total_mistakes,
    count(*) filter (where not resolved) as unresolved_count,
    max(timestamp_ms) as latest_mistake_ms
from public.mistakes
group by owner_id, subject, topic
having count(*) filter (where not resolved) > 0
order by unresolved_count desc, latest_mistake_ms desc;
