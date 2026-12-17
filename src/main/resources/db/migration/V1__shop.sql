create table accounts (
 id bigserial primary key, email text unique not null, hash text not null, admin boolean not null default false
);
create table products (
 id bigserial primary key, name text not null, category text not null, description text not null,
 cents integer not null check(cents > 0), stock integer not null check(stock >= 0)
);
create index category_idx on products(category,id);
create table cart (
 buyer bigint references accounts, product bigint references products, qty integer not null check(qty between 1 and 99),
 primary key (buyer, product)
);
create table orders (
 id bigserial primary key, buyer bigint not null references accounts, request uuid not null,
 mode text not null, status text not null default 'PENDING' check(status in ('PENDING','PAID','FAILED','CANCELLED','SHIPPED','DELIVERED')),
 created timestamptz not null default now(), unique(buyer,request)
);
create index history_idx on orders(buyer,id desc);
create table lines (
 purchase bigint references orders, product bigint references products, name text not null,
 cents integer not null check(cents>0), qty integer not null check(qty>0), primary key(purchase,product)
);
create table outbox (
 purchase bigint primary key references orders, due timestamptz not null, trace uuid not null
);
create index due_idx on outbox(due);
create table payments (
 purchase bigint primary key references orders, paid boolean not null, processed timestamptz not null default now()
);
insert into products(name,category,description,cents,stock) values
('Studio headphones','Audio','Over-ear cushions and a folding frame for long listening sessions.',14900,24),
('Field camera','Photo','Compact body with a wide prime lens and manual focus.',28900,8),
('Arc keyboard','Desk','Low-profile tactile switches in a compact aluminum case.',9900,31),
('Pocket speaker','Audio','A portable speaker with a woven grille and USB-C charging.',5900,19),
('Focus timer','Desk','A tactile countdown dial for distraction-free work.',3500,14),
('Travel lens','Photo','A short telephoto prime for portraits and street details.',17900,6),
('Wave microphone','Audio','Cardioid USB microphone with a desktop stand.',8500,10),
('Reading lamp','Desk','Adjustable arm with three warm light settings.',4900,0);
