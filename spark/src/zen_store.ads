--  Zen Nitro — большие буферы щита (по 16 КБ на направление на каждое из
--  512 соединений, ~25 МБ). Объявлены здесь без начальных значений, чтобы
--  лечь в .bss: память нулями выдаёт загрузчик и только по мере касания, а
--  в файле библиотеки их нет. Щит видит их через Import (Zen_Shield).
--  Copyright (C) 2026 Zen Nitro. GPL-3.0.

with Zen_Types; use Zen_Types;

package Zen_Store with SPARK_Mode => Off is
   pragma Warnings (Off, "*is not referenced*");
   Up_Mem    : Buf_Table  with Export, Convention => C, External_Name => "zen_store_up";
   Dn_Mem    : Buf_Table  with Export, Convention => C, External_Name => "zen_store_dn";
   Fst_Mem   : Buf_Table  with Export, Convention => C, External_Name => "zen_store_fst";
   Name_Mem  : Name_Table with Export, Convention => C, External_Name => "zen_store_name";
   Decoy_Mem : Buf        with Export, Convention => C, External_Name => "zen_store_decoy";
   Junk_Mem  : Buf        with Export, Convention => C, External_Name => "zen_store_junk";
end Zen_Store;
