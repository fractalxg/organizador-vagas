alter table candidatura add column arquivada boolean default false not null;
create table preferencias_local (id integer primary key, meta integer not null);
create table compromisso_local (id uuid primary key, inicio varchar(16) not null, titulo varchar(160) not null);
