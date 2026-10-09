create sequence if not exists order_identifiers start with 1 increment by 1;
alter table orders replica identity full;
alter table order_items replica identity full;
