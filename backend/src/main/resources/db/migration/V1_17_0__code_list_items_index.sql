-- Every read of a code list selects its items by code_list_id. Without an index, it scans the items of all lists.
create index code_list_items_code_list_id_idx
    on code_list_items (code_list_id);
