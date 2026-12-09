--  Проверочная программа щита на ПК: zen-shield <порт> <стратегия> [nomd5].
--  Copyright (C) 2026 Zen Nitro. GPL-3.0.

with System;    use System;
with System.Storage_Elements; use System.Storage_Elements;
with Zen_Jni;
with Zen_Armor;
with Zen_Sys;

package body Zen_Main is

   function Arg_Num (Argv : Address; I : Natural) return C_Int is
      P : Address with Import, Address => Argv + Storage_Offset (I * (Standard'Address_Size / 8));
      S : Bytes (0 .. 15) with Import, Address => P;
      V : C_Int := 0;
   begin
      for K in S'Range loop
         exit when S (K) < 48 or else S (K) > 57;
         V := V * 10 + C_Int (S (K) - 48);
      end loop;
      return V;
   end Arg_Num;

   --  Третий аргумент (любой) — вести себя как Android без TCP-MD5.
   function Main (Argc : C_Int; Argv : Address) return C_Int is
      B : C_Int;
   begin
      if Argc < 3 then
         return 2;
      end if;
      if Argc >= 4 then
         Zen_Sys.Pretend_No_Md5;
      end if;
      B := Zen_Armor.Install;
      pragma Unreferenced (B);
      return Zen_Jni.Shield_Run (Arg_Num (Argv, 1), Arg_Num (Argv, 2));
   end Main;

end Zen_Main;
