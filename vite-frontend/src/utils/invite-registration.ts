export function inviteRegistrationPolicy(policy?: string | null, enabled?: string | null) {
  if (policy === 'required') return 'required';
  if (enabled === 'false') return 'disabled';
  return enabled === 'true' || policy === 'optional' ? 'optional' : 'disabled';
}
