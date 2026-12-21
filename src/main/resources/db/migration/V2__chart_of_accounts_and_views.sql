insert into account (code, name_en, name_ar, type, role, control) values
  ('1100', 'Cash box',                      'الصندوق',                          'ASSET',     'CASH',              false),
  ('1110', 'Bank account',                  'الحساب المصرفي',                   'ASSET',     'BANK',              false),
  ('1200', 'Trade receivables',             'الذمم المدينة',                    'ASSET',     'RECEIVABLE',        true),
  ('1300', 'Inventory',                     'المخزون',                          'ASSET',     'INVENTORY',         true),
  ('1400', 'Input VAT',                     'ضريبة المدخلات',                   'ASSET',     'VAT_INPUT',         true),
  ('1500', 'Prepaid expenses',              'مصروفات مدفوعة مقدماً',            'ASSET',     'PREPAID',           false),
  ('1600', 'Vehicles and equipment',        'المركبات والمعدات',                'ASSET',     'EQUIPMENT',         false),
  ('1690', 'Accumulated depreciation',      'مجمع الإهلاك',                     'ASSET',     'DEPRECIATION',      false),
  ('2100', 'Trade payables',                'الذمم الدائنة',                    'LIABILITY', 'PAYABLE',           true),
  ('2150', 'Goods received, not billed',    'بضاعة مستلمة بلا فاتورة',          'LIABILITY', 'GRNI',              true),
  ('2200', 'Output VAT',                    'ضريبة المخرجات',                   'LIABILITY', 'VAT_OUTPUT',        true),
  ('2300', 'Salaries payable',              'رواتب مستحقة الدفع',               'LIABILITY', 'SALARIES_PAYABLE',  true),
  ('2400', 'End-of-service gratuity',       'مخصص مكافأة نهاية الخدمة',         'LIABILITY', 'GRATUITY',          true),
  ('3100', 'Owner''s capital',              'رأس مال المالك',                   'EQUITY',    'CAPITAL',           false),
  ('3200', 'Retained earnings',             'الأرباح المحتجزة',                 'EQUITY',    'RETAINED',          false),
  ('4100', 'Sales',                         'المبيعات',                         'INCOME',    'SALES',             true),
  ('4190', 'Sales returns',                 'مردودات المبيعات',                 'INCOME',    'SALES_RETURNS',     true),
  ('4900', 'Other income',                  'إيرادات أخرى',                     'INCOME',    'OTHER_INCOME',      false),
  ('5100', 'Cost of goods sold',            'تكلفة البضاعة المباعة',            'EXPENSE',   'COGS',              true),
  ('5150', 'Purchase price differences',    'فروقات أسعار الشراء',              'EXPENSE',   'PRICE_DIFFERENCE',  true),
  ('5200', 'Stock count differences',       'فروقات الجرد',                     'EXPENSE',   'STOCK_DIFFERENCE',  true),
  ('6100', 'Salaries',                      'الرواتب والأجور',                  'EXPENSE',   'SALARIES',          false),
  ('6150', 'End-of-service cost',           'تكلفة نهاية الخدمة',               'EXPENSE',   'GRATUITY_COST',     true),
  ('6200', 'Rent',                          'الإيجار',                          'EXPENSE',   'RENT',              false),
  ('6300', 'Electricity, water and phone',  'الكهرباء والماء والهاتف',          'EXPENSE',   'UTILITIES',         false),
  ('6400', 'Vehicles and fuel',             'المركبات والوقود',                 'EXPENSE',   'FUEL',              false),
  ('6500', 'Depreciation',                  'الإهلاك',                          'EXPENSE',   'DEPRECIATION_COST', false),
  ('6900', 'Bank charges and office costs', 'رسوم مصرفية ومصاريف مكتبية',       'EXPENSE',   'OFFICE',            false);

-- Only from here on: the accounts above are a part of the program and nobody opened them.
create trigger audit after insert or update on account for each row execute function write_audit();

create function today_uae() returns date language sql stable as
  $$ select (now() at time zone 'Asia/Dubai')::date $$;

-- One row per document of every kind: lists, search, trails and the dashboard read from here.
create view document as
  select 'QUOTATION' as kind, q.number, q.doc_date, q.valid_until as due_date, q.customer_id as party_id, q.warehouse_id,
         case when q.status = 'OPEN' and q.valid_until < today_uae() then 'EXPIRED' else q.status end as status,
         q.total, null::bigint as open, null::text as parent, null::text as reference, q.created_by, q.created_at
  from quotation q
union all
  select 'SALES_ORDER', o.number, o.doc_date, o.promised_on, o.customer_id, o.warehouse_id, o.status,
         o.total, null, q.number, null, o.created_by, o.created_at
  from sales_order o left join quotation q on q.id = o.quotation_id
union all
  select 'DELIVERY', d.number, d.doc_date, null, d.customer_id, d.warehouse_id,
         case when d.invoiced then 'INVOICED' else 'TO_INVOICE' end,
         null, null, o.number, null, d.created_by, d.created_at
  from delivery d join sales_order o on o.id = d.order_id
union all
  select 'INVOICE', i.number, i.doc_date, i.due_date, i.customer_id, i.warehouse_id,
         case when i.open = 0 and i.credited = i.total then 'CREDITED'
              when i.open = 0 then 'PAID'
              when i.due_date < today_uae() then 'OVERDUE'
              when i.received > 0 then 'PARTLY_PAID'
              else 'OPEN' end,
         i.total, i.open, d.number, null, i.created_by, i.created_at
  from invoice i join delivery d on d.id = i.delivery_id
union all
  select 'RECEIPT', r.number, r.doc_date, null, r.customer_id, null, 'POSTED', r.amount, null, null, r.reference, r.created_by, r.created_at
  from receipt r
union all
  select 'CREDIT_NOTE', c.number, c.doc_date, null, c.customer_id, c.warehouse_id, 'POSTED', c.total, null, i.number, null, c.created_by, c.created_at
  from credit_note c join invoice i on i.id = c.invoice_id
union all
  select 'PURCHASE_ORDER', o.number, o.doc_date, o.expected_on, o.supplier_id, o.warehouse_id, o.status, o.total, null, null, null, o.created_by, o.created_at
  from purchase_order o
union all
  select 'GOODS_RECEIPT', g.number, g.doc_date, null, g.supplier_id, g.warehouse_id, 'POSTED', null, null, o.number, g.reference, g.created_by, g.created_at
  from goods_receipt g join purchase_order o on o.id = g.order_id
union all
  select 'BILL', b.number, b.doc_date, b.due_date, b.supplier_id, null,
         case when b.status <> 'POSTED' then b.status
              when b.open = 0 then 'PAID'
              when b.due_date < today_uae() then 'OVERDUE'
              when b.paid > 0 then 'PARTLY_PAID'
              else 'OPEN' end,
         b.total, b.open, o.number, b.reference, b.created_by, b.created_at
  from bill b join purchase_order o on o.id = b.order_id
union all
  select 'PAYMENT', p.number, p.doc_date, null, p.supplier_id, null, 'POSTED', p.amount, null, null, p.reference, p.created_by, p.created_at
  from payment p
union all
  select 'TRANSFER', t.number, t.doc_date, null, null, t.from_id, 'POSTED', null, null, null, null, t.created_by, t.created_at
  from stock_transfer t
union all
  select 'STOCK_COUNT', s.number, s.doc_date, null, null, s.warehouse_id, 'POSTED',
         (select sum(value)::bigint from stock_count_line l where l.count_id = s.id), null, null, null, s.created_by, s.created_at
  from stock_count s
union all
  select 'PAYROLL', p.number, p.doc_date, null, null, null, case when p.paid_on is null then 'TO_PAY' else 'PAID' end,
         p.net, null, null, null, p.created_by, p.created_at
  from payroll_run p
union all
  select 'VAT_RETURN', v.number, v.doc_date, null, null, null, 'POSTED', v.output_vat - v.input_vat, null, null, null, v.created_by, v.created_at
  from vat_return v
union all
  select 'JOURNAL', e.number, e.doc_date, null, null, null,
         case when exists (select 1 from journal_entry r where r.reverses_id = e.id) then 'REVERSED' else 'POSTED' end,
         (select sum(debit)::bigint from journal_line l where l.entry_id = e.id), null, e.source, null, e.created_by, e.created_at
  from journal_entry e;
