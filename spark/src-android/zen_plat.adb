with Zen_Types; use Zen_Types;
package body Zen_Plat is
   function Android_Log_Write (Prio : C_Int; Tag, Text : System.Address) return C_Int
     with Import, Convention => C, External_Name => "__android_log_write";

   Tag : constant Bytes (0 .. 9) := (90, 101, 110, 83, 104, 105, 101, 108, 100, 0);  --  "ZenShield"

   procedure Write_Log (Msg : System.Address; Len : Natural) is
      N   : constant Natural := Natural'Min (Len, 1000);
      Src : Bytes (0 .. 999) with Import, Address => Msg;
      Out_Buf : Bytes (0 .. 1000);
      R   : C_Int;
   begin
      for I in 0 .. N - 1 loop
         Out_Buf (I) := Src (I);
      end loop;
      Out_Buf (N) := 0;
      R := Android_Log_Write (4, Tag'Address, Out_Buf'Address);
      pragma Unreferenced (R);
   end Write_Log;
end Zen_Plat;
