import Link from "next/link";
import { PageTitle } from "@/components/ui";

export default function NotFound() {
  return <><PageTitle title="This page does not exist" /><Link href="/" className="text-ember underline">Go to the studio</Link></>;
}
