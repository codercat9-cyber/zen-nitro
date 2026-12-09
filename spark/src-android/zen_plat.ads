--  Android (bionic): errno и журнал logcat.
with System;
package Zen_Plat is
   Errno_Name : constant String := "__errno";
   --  Строка Msg (Len байт, без завершающего нуля) — в logcat с тегом ZenShield.
   procedure Write_Log (Msg : System.Address; Len : Natural);
end Zen_Plat;
