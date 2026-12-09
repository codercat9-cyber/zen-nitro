--  Copyright (C) 2026 Zen Nitro. GPL-3.0.

with Zen_Armor;
with Zen_Shield;

package body Zen_Jni with SPARK_Mode => Off is

   function Armor (Env, Cls : System.Address) return C_Int is
     (Zen_Armor.Install);
   function Sigsys_Count (Env, Cls : System.Address) return C_Int is
     (Zen_Armor.Sigsys_Count);
   function Last_Syscall (Env, Cls : System.Address) return C_Int is
     (Zen_Armor.Last_Syscall);
   function File_Limit (Env, Cls : System.Address) return C_Int is
     (Zen_Armor.File_Limit);

   --  Версия библиотеки: 4.0.0 → 40000.
   function Version (Env, Cls : System.Address) return C_Int is (40_000);

   function Shield_Run (Port, Strategy : C_Int) return C_Int is
      Code : Integer;
   begin
      if Port < 1 or else Port > 65_535 or else Strategy < 0 then
         return -2;
      end if;
      Zen_Shield.Run (Natural (Port), Natural (Strategy), Code);
      return C_Int (Code);
   end Shield_Run;

   function Shield (Env, Cls : System.Address; Port, Strategy : C_Int) return C_Int is
     (Shield_Run (Port, Strategy));

end Zen_Jni;
