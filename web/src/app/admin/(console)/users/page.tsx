"use client";
import PageHeader from "@/components/signature/PageHeader";
import AccountUsers from "@/components/signature/AccountUsers";
import { pageById } from "@/components/signature/navigation";
export default function Page() { return <><PageHeader page={pageById("users")!} tenant={false} /><AccountUsers endpoint="/api/admin/users" canManage platform /></>; }
