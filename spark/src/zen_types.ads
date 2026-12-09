--  Zen Nitro — общие типы SPARK-кода (щит и броня).
--  Copyright (C) 2026 Zen Nitro. GPL-3.0.

with Zen_Abi;

package Zen_Types with Pure, SPARK_Mode is

   type Byte is mod 2 ** 8 with Size => 8;

   --  Ёмкость буфера одного направления: 16 КБ данных и запас на вставки
   --  щита (заголовки TLS-записей при разрезе, байт срочных данных).
   Data_Max : constant := 16_384;
   Buf_Cap  : constant := Data_Max + 64;

   subtype Buf_Index is Natural range 0 .. Buf_Cap - 1;
   subtype Buf_Len   is Natural range 0 .. Buf_Cap;

   type Bytes is array (Natural range <>) of Byte;
   subtype Buf is Bytes (Buf_Index);

   type C_Int is range -2 ** 31 .. 2 ** 31 - 1 with Size => 32;
   type C_Short is range -2 ** 15 .. 2 ** 15 - 1 with Size => 16;
   type C_U32 is mod 2 ** 32 with Size => 32;
   type C_Long is range
     -(2 ** (Zen_Abi.Long_Size * 8 - 1)) .. 2 ** (Zen_Abi.Long_Size * 8 - 1) - 1
     with Size => Zen_Abi.Long_Size * 8;
   type C_Size is mod 2 ** (Zen_Abi.Ptr_Size * 8)
     with Size => Zen_Abi.Ptr_Size * 8;

   type Ms is range -2 ** 62 .. 2 ** 62;   --  монотонное время, миллисекунды

   --  Адрес назначения в виде байтов sockaddr: семейство, порт, адрес.
   type Ip_Kind is (No_Ip, Ip4, Ip6);
   subtype Ip_Bytes is Bytes (0 .. 15);
   type Endpoint is record
      Kind : Ip_Kind;
      Addr : Ip_Bytes;       --  для IPv4 заняты первые 4 байта
      Port : Natural range 0 .. 65_535;
   end record;

   No_Endpoint : constant Endpoint := (No_Ip, (others => 0), 0);

   --  Таблица соединений щита.
   Max_Conn : constant := 512;
   subtype Slot is Positive range 1 .. Max_Conn;
   type Buf_Table is array (Slot) of Buf;
   subtype Name_Buf is Bytes (0 .. 254);
   type Name_Table is array (Slot) of Name_Buf;

end Zen_Types;
