export type Row = Record<string, any>;
export interface Profile {
  id: number;
  username: string;
  displayName: string;
  role: string;
}
export interface Membership {
  communityId: number | null;
  membershipId?: number | null;
  balance?: number | null;
  applications?: Row[];
  pending: {
    id: number;
    communityId?: number;
    status?: string;
    applicationType?: string;
  } | null;
}
export interface Ledger {
  accounts: Row[];
  entries: Row[];
  carbonKg: number | string;
}

