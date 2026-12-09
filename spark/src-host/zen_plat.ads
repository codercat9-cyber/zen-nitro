--  ПК (glibc): errno и журнал в stderr — для проверки щита на компьютере.
with System;
package Zen_Plat is
   Errno_Name : constant String := "__errno_location";
   procedure Write_Log (Msg : System.Address; Len : Natural);
end Zen_Plat;
