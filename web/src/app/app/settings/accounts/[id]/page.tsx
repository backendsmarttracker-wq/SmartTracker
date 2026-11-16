import AccountWorkspace from "@/components/signature/AccountWorkspace";
export default async function Page({ params }: { params: Promise<{ id: string }> }) { const { id } = await params; return <AccountWorkspace id={id} />; }
