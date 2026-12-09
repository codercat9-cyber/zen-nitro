with Zen_Types; use Zen_Types;
package body Zen_Plat is
   function C_Write (Fd : C_Int; B : System.Address; N : C_Size) return C_Long
     with Import, Convention => C, External_Name => "write";
   Nl : constant Bytes (0 .. 0) := (0 => 10);
   procedure Write_Log (Msg : System.Address; Len : Natural) is
      R1, R2 : C_Long;
   begin
      R1 := C_Write (2, Msg, C_Size (Len));
      R2 := C_Write (2, Nl'Address, 1);
      pragma Unreferenced (R1, R2);
   end Write_Log;
end Zen_Plat;
