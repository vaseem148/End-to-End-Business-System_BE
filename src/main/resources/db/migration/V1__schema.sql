-- All money is in fils (1 AED = 100 fils) as bigint, all quantities are whole units.

-- People who sign in ------------------------------------------------------------------------

create table app_user (
  id            bigint generated always as identity primary key,
  email         text        not null unique check (email = lower(email)),
  name_en       text        not null,
  name_ar       text        not null,
  role          text        not null check (role in ('OWNER', 'SALES', 'BUYER', 'ACCOUNTANT', 'WAREHOUSE')),
  password_hash text        not null,
  active        boolean     not null default true,
  created_at    timestamptz not null default now()
);

create table refresh_token (
  id         bigint generated always as identity primary key,
  user_id    bigint      not null references app_user,
  family     uuid        not null,
  token_hash bytea       not null unique,
  expires_at timestamptz not null,
  used_at    timestamptz,
  revoked_at timestamptz
);
create index on refresh_token (family);
create index on refresh_token (expires_at);

-- The company and its master data -----------------------------------------------------------

create table company (
  id           int primary key default 1 check (id = 1),
  name_en      text not null,
  name_ar      text not null,
  trn          text not null,
  trade_licence text not null,
  address_en   text not null,
  address_ar   text not null,
  emirate      text not null check (emirate in ('AUH', 'DXB', 'SHJ', 'AJM', 'UAQ', 'RAK', 'FUJ')),
  phone        text not null,
  employer_id  text not null check (employer_id ~ '^\d{13}$'),
  routing_code text not null check (routing_code ~ '^\d{9}$'),
  iban         text not null,
  books_start  date not null,
  demo_built_at timestamptz
);

create table warehouse (
  id      bigint generated always as identity primary key,
  code    text not null unique,
  name_en text not null,
  name_ar text not null,
  emirate text not null check (emirate in ('AUH', 'DXB', 'SHJ', 'AJM', 'UAQ', 'RAK', 'FUJ'))
);

create table party (
  id           bigint generated always as identity primary key,
  kind         text    not null check (kind in ('CUSTOMER', 'SUPPLIER')),
  code         text    not null unique,
  name_en      text    not null,
  name_ar      text    not null,
  trn          text,
  emirate      text,
  country      text check (country ~ '^[A-Z]{2}$'),
  export       boolean not null default false,
  phone        text,
  email        text,
  address      text,
  terms_days   int     not null default 30 check (terms_days between 0 and 180),
  credit_limit bigint  not null default 0 check (credit_limit >= 0),
  active       boolean not null default true
);

create table product (
  id             bigint generated always as identity primary key,
  sku            text    not null unique,
  name_en        text    not null,
  name_ar        text    not null,
  category       text    not null,
  unit           text    not null,
  sale_price     bigint  not null check (sale_price > 0),
  purchase_price bigint  not null check (purchase_price > 0),
  supplier_id    bigint references party,
  reorder_point  int     not null default 0 check (reorder_point >= 0),
  reorder_qty    int     not null default 1 check (reorder_qty > 0),
  active         boolean not null default true
);

-- Document numbers without gaps ------------------------------------------------------------
-- The number is taken inside the transaction of the document. If the document is rolled back,
-- so is the number. Nobody can insert a document with a number of their own.

create table number_series (
  prefix text not null,
  year   int  not null,
  last   int  not null,
  primary key (prefix, year)
);

create function assign_number() returns trigger language plpgsql as $$
declare
  y int := extract(year from new.doc_date);
  n int;
begin
  insert into number_series (prefix, year, last) values (tg_argv[0], y, 1)
  on conflict (prefix, year) do update set last = number_series.last + 1
  returning last into n;
  new.number := tg_argv[0] || '-' || y || '-' || case when n < 10000 then lpad(n::text, 4, '0') else n::text end;
  return new;
end $$;

create function forbid_change() returns trigger language plpgsql as $$
begin
  raise exception '% is append-only: % is not allowed', tg_table_name, lower(tg_op)
    using errcode = 'restrict_violation', constraint = 'append_only';
end $$;

-- The ledger ---------------------------------------------------------------------------------

create table account (
  code    text primary key check (code ~ '^[1-6][0-9]{3}$'),
  name_en text    not null,
  name_ar text    not null,
  type    text    not null check (type in ('ASSET', 'LIABILITY', 'EQUITY', 'INCOME', 'EXPENSE')),
  -- What the documents post to it. Accounts that the company added itself have none.
  role    text    unique,
  -- Control accounts move only through documents; nobody may write a journal by hand to them.
  control boolean not null default false,
  constraint type_follows_code check (
    type = (array['ASSET', 'LIABILITY', 'EQUITY', 'INCOME', 'EXPENSE', 'EXPENSE'])[left(code, 1)::int])
);

create table fiscal_period (
  month     date primary key check (extract(day from month) = 1),
  closed_at timestamptz,
  closed_by bigint references app_user
);

create table journal_entry (
  id          bigint generated always as identity primary key,
  number      text        not null unique,
  doc_date    date        not null,
  memo        text        not null check (length(memo) between 1 and 300),
  source      text,
  reverses_id bigint unique references journal_entry,
  created_by  bigint      not null references app_user,
  created_at  timestamptz not null
);
create index on journal_entry (doc_date, id);
create index on journal_entry (source);

create table journal_line (
  id           bigint generated always as identity primary key,
  entry_id     bigint not null references journal_entry,
  line_no      int    not null,
  account_code text   not null references account,
  debit        bigint not null default 0 check (debit >= 0),
  credit       bigint not null default 0 check (credit >= 0),
  party_id     bigint references party,
  unique (entry_id, line_no),
  constraint one_side check ((debit = 0) <> (credit = 0))
);
create index on journal_line (account_code, entry_id);

create trigger number before insert on journal_entry for each row execute function assign_number('JE');

-- Nothing is posted into a closed month. The shared lock makes a posting and the closing of its
-- month wait for each other, so that no entry slips in while the month is being closed.
create function check_period_open() returns trigger language plpgsql as $$
declare p fiscal_period;
begin
  select * into p from fiscal_period where month = date_trunc('month', new.doc_date)::date for share;
  if not found then
    raise exception 'There is no accounting period for %', new.doc_date
      using errcode = 'check_violation', constraint = 'period_missing';
  end if;
  if p.closed_at is not null then
    raise exception 'The month of % is closed', new.doc_date
      using errcode = 'check_violation', constraint = 'period_closed';
  end if;
  return new;
end $$;
create trigger period_open before insert on journal_entry for each row execute function check_period_open();

-- A closed month stays closed: the figures that were reported for it cannot move any more.
create function keep_period_closed() returns trigger language plpgsql as $$
begin
  if tg_op = 'DELETE' or old.closed_at is not null or new.month <> old.month then
    raise exception 'The month of % stays as it is', old.month
      using errcode = 'restrict_violation', constraint = 'period_closed';
  end if;
  return new;
end $$;
create trigger keep_closed before update or delete on fiscal_period for each row execute function keep_period_closed();

create function check_entry_balanced() returns trigger language plpgsql as $$
declare
  e bigint := case when tg_table_name = 'journal_entry' then to_jsonb(new) ->> 'id' else to_jsonb(new) ->> 'entry_id' end;
  d bigint; c bigint; n int;
begin
  select coalesce(sum(debit), 0), coalesce(sum(credit), 0), count(*) into d, c, n from journal_line where entry_id = e;
  if n < 2 or d <> c then
    raise exception 'Journal entry % does not balance: debit %, credit %, % lines', e, d, c, n
      using errcode = 'check_violation', constraint = 'entry_balanced';
  end if;
  return null;
end $$;
create constraint trigger entry_balanced after insert on journal_entry
  deferrable initially deferred for each row execute function check_entry_balanced();
create constraint trigger line_balanced after insert on journal_line
  deferrable initially deferred for each row execute function check_entry_balanced();

-- Without this, a balanced pair of lines could be added to an old entry, even in a closed month.
create function check_same_transaction() returns trigger language plpgsql as $$
begin
  if not exists (select 1 from journal_entry where id = new.entry_id and xmin = pg_current_xact_id()::xid) then
    raise exception 'Lines can only be written together with their entry'
      using errcode = 'restrict_violation', constraint = 'append_only';
  end if;
  return new;
end $$;
create trigger same_transaction before insert on journal_line for each row execute function check_same_transaction();

create trigger append_only before update or delete on journal_entry for each row execute function forbid_change();
create trigger append_only before update or delete on journal_line for each row execute function forbid_change();
create trigger no_truncate before truncate on journal_entry execute function forbid_change();
create trigger no_truncate before truncate on journal_line execute function forbid_change();

-- Stock --------------------------------------------------------------------------------------
-- stock_level and stock_value are projections of stock_move and of the reservations on order
-- lines. Triggers keep them, the CHECKs on them are what makes overselling impossible.

create table stock_level (
  product_id   bigint not null references product,
  warehouse_id bigint not null references warehouse,
  on_hand      int    not null default 0,
  reserved     int    not null default 0,
  primary key (product_id, warehouse_id),
  constraint stock_not_negative check (on_hand >= 0),
  constraint stock_not_reserved_twice check (reserved >= 0 and reserved <= on_hand)
);

create table stock_value (
  product_id bigint primary key references product,
  on_hand    int    not null default 0 check (on_hand >= 0),
  value      bigint not null default 0,
  last_cost  bigint not null default 0,
  constraint stock_value_sane check (value >= 0 and (on_hand > 0 or value = 0))
);

create table stock_move (
  id           bigint generated always as identity primary key,
  product_id   bigint      not null references product,
  warehouse_id bigint      not null references warehouse,
  kind         text        not null check (kind in ('OPENING', 'RECEIPT', 'DELIVERY', 'RETURN', 'TRANSFER', 'COUNT')),
  qty          int         not null check (qty <> 0),
  value        bigint      not null,
  source       text        not null,
  entry_id     bigint references journal_entry,
  moved_on     date        not null,
  created_at   timestamptz not null,
  constraint value_follows_qty check (value = 0 or sign(value) = sign(qty)),
  constraint value_is_posted check (value = 0 or entry_id is not null)
);
create index on stock_move (product_id, id);
create index on stock_move (entry_id);
create index on stock_move (source);

create function apply_stock_move() returns trigger language plpgsql as $$
begin
  insert into stock_level (product_id, warehouse_id, on_hand) values (new.product_id, new.warehouse_id, 0)
  on conflict do nothing;
  update stock_level set on_hand = on_hand + new.qty
  where product_id = new.product_id and warehouse_id = new.warehouse_id;
  insert into stock_value (product_id) values (new.product_id) on conflict do nothing;
  update stock_value
  set on_hand = on_hand + new.qty,
      value = value + new.value,
      last_cost = case when new.value <> 0 then round(new.value::numeric / new.qty) else last_cost end
  where product_id = new.product_id;
  return null;
end $$;
create trigger apply after insert on stock_move for each row execute function apply_stock_move();

create trigger append_only before update or delete on stock_move for each row execute function forbid_change();
create trigger no_truncate before truncate on stock_move execute function forbid_change();

-- The value that an entry moves in the warehouse equals what it posts to the inventory account.
-- If this holds for every single entry, it holds for the totals.
create function check_stock_equals_ledger() returns trigger language plpgsql as $$
declare moved bigint; posted bigint;
begin
  if new.entry_id is null then return null; end if;
  select coalesce(sum(value), 0) into moved from stock_move where entry_id = new.entry_id;
  select coalesce(sum(l.debit - l.credit), 0) into posted
  from journal_line l join account a on a.code = l.account_code
  where l.entry_id = new.entry_id and a.role = 'INVENTORY';
  if moved <> posted then
    raise exception 'Stock moved by % but the ledger by %', moved, posted
      using errcode = 'check_violation', constraint = 'stock_equals_ledger';
  end if;
  return null;
end $$;
create constraint trigger stock_equals_ledger after insert on stock_move
  deferrable initially deferred for each row execute function check_stock_equals_ledger();
create constraint trigger ledger_equals_stock after insert on journal_line
  deferrable initially deferred for each row execute function check_stock_equals_ledger();

create table stock_transfer (
  id         bigint generated always as identity primary key,
  number     text        not null unique,
  doc_date   date        not null,
  from_id    bigint      not null references warehouse,
  to_id      bigint      not null references warehouse,
  note       text,
  created_by bigint      not null references app_user,
  created_at timestamptz not null,
  check (from_id <> to_id)
);
create table stock_transfer_line (
  id          bigint generated always as identity primary key,
  transfer_id bigint not null references stock_transfer,
  line_no     int    not null,
  product_id  bigint not null references product,
  qty         int    not null check (qty > 0)
);
create index on stock_transfer_line (transfer_id);

create table stock_count (
  id           bigint generated always as identity primary key,
  number       text        not null unique,
  doc_date     date        not null,
  warehouse_id bigint      not null references warehouse,
  note         text,
  created_by   bigint      not null references app_user,
  created_at   timestamptz not null
);
create table stock_count_line (
  id         bigint generated always as identity primary key,
  count_id   bigint not null references stock_count,
  line_no    int    not null,
  product_id bigint not null references product,
  expected   int    not null,
  counted    int    not null check (counted >= 0),
  value      bigint not null
);
create index on stock_count_line (count_id);

-- Sales ---------------------------------------------------------------------------------------

create table quotation (
  id           bigint generated always as identity primary key,
  number       text        not null unique,
  doc_date     date        not null,
  valid_until  date        not null,
  customer_id  bigint      not null references party,
  warehouse_id bigint      not null references warehouse,
  status       text        not null check (status in ('OPEN', 'ACCEPTED', 'DECLINED')),
  note         text,
  net          bigint      not null,
  vat          bigint      not null,
  total        bigint      not null check (total = net + vat),
  created_by   bigint      not null references app_user,
  created_at   timestamptz not null,
  version      int         not null default 0
);
create index on quotation (customer_id);
create table quotation_line (
  id           bigint generated always as identity primary key,
  quotation_id bigint not null references quotation,
  line_no      int    not null,
  product_id   bigint not null references product,
  qty          int    not null check (qty > 0),
  unit_price   bigint not null check (unit_price >= 0),
  vat_bp       int    not null check (vat_bp in (0, 500)),
  net          bigint not null,
  vat          bigint not null
);
create index on quotation_line (quotation_id);

create table sales_order (
  id           bigint generated always as identity primary key,
  number       text        not null unique,
  doc_date     date        not null,
  promised_on  date        not null,
  quotation_id bigint unique references quotation,
  customer_id  bigint      not null references party,
  warehouse_id bigint      not null references warehouse,
  status       text        not null check (status in ('DRAFT', 'WAITING', 'CONFIRMED', 'PARTLY_DELIVERED', 'DELIVERED', 'REJECTED', 'CANCELLED')),
  note         text,
  reason       text,
  net          bigint      not null,
  vat          bigint      not null,
  total        bigint      not null check (total = net + vat),
  created_by   bigint      not null references app_user,
  created_at   timestamptz not null,
  approved_by  bigint references app_user,
  approved_at  timestamptz,
  version      int         not null default 0,
  constraint four_eyes check (approved_by <> created_by)
);
create index on sales_order (customer_id);
create index on sales_order (status);
create table sales_order_line (
  id         bigint generated always as identity primary key,
  order_id   bigint not null references sales_order,
  line_no    int    not null,
  product_id bigint not null references product,
  qty        int    not null check (qty > 0),
  unit_price bigint not null check (unit_price >= 0),
  vat_bp     int    not null check (vat_bp in (0, 500)),
  net        bigint not null,
  vat        bigint not null,
  reserved   int    not null default 0,
  delivered  int    not null default 0,
  constraint not_more_than_ordered check (reserved >= 0 and delivered >= 0 and reserved + delivered <= qty),
  unique (order_id, product_id)
);

create function apply_reservation() returns trigger language plpgsql as $$
begin
  if new.reserved <> old.reserved then
    update stock_level set reserved = reserved + new.reserved - old.reserved
    where product_id = new.product_id
      and warehouse_id = (select warehouse_id from sales_order where id = new.order_id);
    if not found then
      raise exception 'Nothing of this product is in stock'
        using errcode = 'check_violation', constraint = 'stock_not_reserved_twice';
    end if;
  end if;
  return null;
end $$;
create trigger reservation after update of reserved on sales_order_line
  for each row execute function apply_reservation();

create table delivery (
  id           bigint generated always as identity primary key,
  number       text        not null unique,
  doc_date     date        not null,
  order_id     bigint      not null references sales_order,
  customer_id  bigint      not null references party,
  warehouse_id bigint      not null references warehouse,
  invoiced     boolean     not null default false,
  note         text,
  created_by   bigint      not null references app_user,
  created_at   timestamptz not null,
  version      int         not null default 0
);
create index on delivery (order_id);
create table delivery_line (
  id            bigint generated always as identity primary key,
  delivery_id   bigint not null references delivery,
  line_no       int    not null,
  order_line_id bigint not null references sales_order_line,
  product_id    bigint not null references product,
  qty           int    not null check (qty > 0),
  cost          bigint not null check (cost >= 0)
);
create index on delivery_line (delivery_id);

create table invoice (
  id           bigint generated always as identity primary key,
  number       text        not null unique,
  doc_date     date        not null,
  due_date     date        not null,
  delivery_id  bigint      not null unique references delivery,
  order_id     bigint      not null references sales_order,
  customer_id  bigint      not null references party,
  warehouse_id bigint      not null references warehouse,
  note         text,
  net          bigint      not null,
  vat          bigint      not null,
  total        bigint      not null check (total = net + vat),
  received     bigint      not null default 0 check (received >= 0),
  credited     bigint      not null default 0 check (credited >= 0),
  open         bigint generated always as (total - received - credited) stored,
  created_by   bigint      not null references app_user,
  created_at   timestamptz not null,
  version      int         not null default 0,
  constraint not_overpaid check (received + credited <= total)
);
create index on invoice (customer_id) where open > 0;
create index on invoice (order_id);
create table invoice_line (
  id         bigint generated always as identity primary key,
  invoice_id bigint not null references invoice,
  line_no    int    not null,
  product_id bigint not null references product,
  qty        int    not null check (qty > 0),
  unit_price bigint not null,
  vat_bp     int    not null,
  net        bigint not null,
  vat        bigint not null,
  cost       bigint not null,
  credited   int    not null default 0,
  constraint not_credited_twice check (credited between 0 and qty)
);
create index on invoice_line (invoice_id);

create table receipt (
  id          bigint generated always as identity primary key,
  number      text        not null unique,
  doc_date    date        not null,
  customer_id bigint      not null references party,
  method      text        not null check (method in ('BANK', 'CASH')),
  reference   text,
  amount      bigint      not null check (amount > 0),
  created_by  bigint      not null references app_user,
  created_at  timestamptz not null
);
create table receipt_allocation (
  receipt_id bigint not null references receipt,
  invoice_id bigint not null references invoice,
  amount     bigint not null check (amount > 0),
  primary key (receipt_id, invoice_id)
);
create index on receipt_allocation (invoice_id);

create table credit_note (
  id           bigint generated always as identity primary key,
  number       text        not null unique,
  doc_date     date        not null,
  invoice_id   bigint      not null references invoice,
  customer_id  bigint      not null references party,
  warehouse_id bigint      not null references warehouse,
  reason       text        not null,
  restocked    boolean     not null,
  net          bigint      not null,
  vat          bigint      not null,
  total        bigint      not null check (total = net + vat),
  applied      bigint      not null check (applied >= 0),
  refunded     bigint      not null check (refunded >= 0),
  created_by   bigint      not null references app_user,
  created_at   timestamptz not null,
  check (applied + refunded = total)
);
create index on credit_note (invoice_id);
create table credit_note_line (
  id              bigint generated always as identity primary key,
  credit_note_id  bigint not null references credit_note,
  line_no         int    not null,
  invoice_line_id bigint not null references invoice_line,
  product_id      bigint not null references product,
  qty             int    not null check (qty > 0),
  net             bigint not null,
  vat             bigint not null,
  cost            bigint not null
);
create index on credit_note_line (credit_note_id);

-- Purchasing ----------------------------------------------------------------------------------

create table purchase_order (
  id           bigint generated always as identity primary key,
  number       text        not null unique,
  doc_date     date        not null,
  expected_on  date        not null,
  supplier_id  bigint      not null references party,
  warehouse_id bigint      not null references warehouse,
  status       text        not null check (status in ('WAITING', 'APPROVED', 'PARTLY_RECEIVED', 'RECEIVED', 'REJECTED', 'CANCELLED')),
  note         text,
  reason       text,
  net          bigint      not null,
  vat          bigint      not null,
  total        bigint      not null check (total = net + vat),
  created_by   bigint      not null references app_user,
  created_at   timestamptz not null,
  approved_by  bigint references app_user,
  approved_at  timestamptz,
  version      int         not null default 0,
  constraint four_eyes check (approved_by <> created_by)
);
create index on purchase_order (supplier_id);
create index on purchase_order (status);
create table purchase_order_line (
  id         bigint generated always as identity primary key,
  order_id   bigint not null references purchase_order,
  line_no    int    not null,
  product_id bigint not null references product,
  qty        int    not null check (qty > 0),
  unit_price bigint not null check (unit_price >= 0),
  vat_bp     int    not null check (vat_bp in (0, 500)),
  net        bigint not null,
  vat        bigint not null,
  received   int    not null default 0,
  billed     int    not null default 0,
  constraint not_more_than_ordered check (received between 0 and qty),
  constraint not_billed_before_received check (billed between 0 and received),
  unique (order_id, product_id)
);

create table goods_receipt (
  id           bigint generated always as identity primary key,
  number       text        not null unique,
  doc_date     date        not null,
  order_id     bigint      not null references purchase_order,
  supplier_id  bigint      not null references party,
  warehouse_id bigint      not null references warehouse,
  reference    text,
  note         text,
  created_by   bigint      not null references app_user,
  created_at   timestamptz not null
);
create index on goods_receipt (order_id);
create table goods_receipt_line (
  id            bigint generated always as identity primary key,
  receipt_id    bigint not null references goods_receipt,
  line_no       int    not null,
  order_line_id bigint not null references purchase_order_line,
  product_id    bigint not null references product,
  qty           int    not null check (qty > 0),
  value         bigint not null
);
create index on goods_receipt_line (receipt_id);

create table bill (
  id            bigint generated always as identity primary key,
  number        text        not null unique,
  doc_date      date        not null,
  due_date      date        not null,
  order_id      bigint      not null references purchase_order,
  supplier_id   bigint      not null references party,
  reference     text        not null,
  status        text        not null check (status in ('HELD', 'POSTED', 'REJECTED')),
  reason        text,
  net           bigint      not null,
  vat           bigint      not null,
  total         bigint      not null check (total = net + vat),
  paid          bigint      not null default 0 check (paid >= 0),
  open          bigint generated always as (case when status = 'POSTED' then total - paid else 0 end) stored,
  created_by    bigint      not null references app_user,
  created_at    timestamptz not null,
  decided_by    bigint references app_user,
  version       int         not null default 0,
  constraint bill_not_overpaid check (paid <= total)
);
create unique index bill_entered_once on bill (supplier_id, lower(reference)) where status <> 'REJECTED';
create index on bill (order_id);
create table bill_line (
  id            bigint generated always as identity primary key,
  bill_id       bigint not null references bill,
  line_no       int    not null,
  order_line_id bigint not null references purchase_order_line,
  product_id    bigint not null references product,
  qty           int    not null check (qty > 0),
  unit_price    bigint not null check (unit_price >= 0),
  vat_bp        int    not null,
  net           bigint not null,
  vat           bigint not null
);
create index on bill_line (bill_id);

create table payment (
  id          bigint generated always as identity primary key,
  number      text        not null unique,
  doc_date    date        not null,
  supplier_id bigint      not null references party,
  method      text        not null check (method in ('BANK', 'CASH')),
  reference   text,
  amount      bigint      not null check (amount > 0),
  created_by  bigint      not null references app_user,
  created_at  timestamptz not null
);
create table payment_allocation (
  payment_id bigint not null references payment,
  bill_id    bigint not null references bill,
  amount     bigint not null check (amount > 0),
  primary key (payment_id, bill_id)
);
create index on payment_allocation (bill_id);

-- People --------------------------------------------------------------------------------------

create table employee (
  id           bigint generated always as identity primary key,
  code         text   not null unique,
  name_en      text   not null,
  name_ar      text   not null,
  position_en  text   not null,
  position_ar  text   not null,
  joined_on    date   not null,
  left_on      date,
  basic        bigint not null check (basic > 0),
  housing      bigint not null default 0 check (housing >= 0),
  transport    bigint not null default 0 check (transport >= 0),
  person_id    text   not null check (person_id ~ '^\d{14}$'),
  routing_code text   not null check (routing_code ~ '^\d{9}$'),
  iban         text   not null check (iban ~ '^AE\d{21}$'),
  -- What had been earned towards the end-of-service gratuity when the books started.
  opening_gratuity bigint not null default 0
);

create table payroll_run (
  id         bigint generated always as identity primary key,
  number     text        not null unique,
  doc_date   date        not null,
  month      date        not null unique check (extract(day from month) = 1),
  gross      bigint      not null,
  deductions bigint      not null,
  net        bigint      not null check (net = gross - deductions),
  gratuity   bigint      not null,
  paid_on    date,
  created_by bigint      not null references app_user,
  created_at timestamptz not null,
  version    int         not null default 0
);
create table payroll_line (
  id          bigint generated always as identity primary key,
  run_id      bigint not null references payroll_run,
  line_no     int    not null,
  employee_id bigint not null references employee,
  basic       bigint not null,
  housing     bigint not null,
  transport   bigint not null,
  additions   bigint not null default 0 check (additions >= 0),
  unpaid_days int    not null default 0 check (unpaid_days between 0 and 30),
  deductions  bigint not null default 0 check (deductions >= 0),
  net         bigint not null check (net = basic + housing + transport + additions - deductions and net >= 0),
  gratuity    bigint not null,
  unique (run_id, employee_id)
);

create table vat_return (
  id           bigint generated always as identity primary key,
  number       text        not null unique,
  doc_date     date        not null,
  period_start date        not null unique,
  period_end   date        not null,
  output_vat   bigint      not null,
  input_vat    bigint      not null,
  created_by   bigint      not null references app_user,
  created_at   timestamptz not null
);

-- Numbers, and no deletes, for all documents -------------------------------------------------

do $$
declare d record;
begin
  for d in select * from (values
    ('quotation', 'QT'), ('sales_order', 'SO'), ('delivery', 'DN'), ('invoice', 'INV'), ('receipt', 'RC'),
    ('credit_note', 'CN'), ('purchase_order', 'PO'), ('goods_receipt', 'GR'), ('bill', 'BILL'), ('payment', 'PAY'),
    ('stock_transfer', 'TR'), ('stock_count', 'SC'), ('payroll_run', 'PR'), ('vat_return', 'VAT')) v(tbl, prefix)
  loop
    execute format('create trigger number before insert on %I for each row execute function assign_number(%L)', d.tbl, d.prefix);
    execute format('create trigger no_delete before delete on %I for each row execute function forbid_change()', d.tbl);
  end loop;
end $$;

-- Audit log -------------------------------------------------------------------------------------
-- Written by the database, so that no code path can forget it. The application says who is
-- acting through two transaction-local settings.

create table audit_log (
  id       bigint generated always as identity primary key,
  at       timestamptz not null,
  actor_id bigint references app_user,
  entity   text        not null,
  ref      text        not null,
  action   text        not null,
  changes  jsonb       not null
);
create index on audit_log (at desc, id desc);
create index on audit_log (ref);
create trigger append_only before update or delete on audit_log for each row execute function forbid_change();
create trigger no_truncate before truncate on audit_log execute function forbid_change();

create function write_audit() returns trigger language plpgsql as $$
declare
  hidden constant text[] := array['id', 'version', 'created_at', 'created_by', 'open'];
  before jsonb := case when tg_op = 'UPDATE' then to_jsonb(old) - hidden else '{}'::jsonb end;
  after  jsonb := to_jsonb(new) - hidden;
  diff   jsonb;
begin
  select jsonb_object_agg(a.key, jsonb_build_array(before -> a.key, a.value)) into diff
  from jsonb_each(after) a
  where a.value is distinct from before -> a.key and not (tg_op = 'INSERT' and a.value = 'null'::jsonb);
  if diff is null then return null; end if;
  insert into audit_log (at, actor_id, entity, ref, action, changes)
  values (
    coalesce(nullif(current_setting('mizan.now', true), '')::timestamptz, now()),
    nullif(current_setting('mizan.actor', true), '')::bigint,
    tg_table_name,
    coalesce(after ->> 'number', after ->> 'code', after ->> 'sku', after ->> 'month', to_jsonb(new) ->> 'id'),
    case
      when tg_op = 'INSERT' then 'CREATED'
      when diff ? 'status' then diff -> 'status' ->> 1
      when diff ? 'closed_at' then 'CLOSED'
      else 'CHANGED'
    end,
    diff);
  return null;
end $$;

do $$
declare t text;
begin
  foreach t in array array['quotation', 'sales_order', 'delivery', 'invoice', 'receipt', 'credit_note', 'purchase_order',
    'goods_receipt', 'bill', 'payment', 'stock_transfer', 'stock_count', 'journal_entry', 'payroll_run', 'vat_return',
    'party', 'product', 'employee', 'fiscal_period']
  loop
    execute format('create trigger audit after insert or update on %I for each row execute function write_audit()', t);
  end loop;
end $$;
