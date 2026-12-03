const $ = (id) => document.getElementById(id);
$('accept-owner-invitation-form').addEventListener('submit', async (event) => {
  event.preventDefault();
  const button = $('accept-owner-invitation-submit');
  const status = $('accept-owner-invitation-status');
  const resultPanel = $('accepted-owner-invitation-result');
  button.disabled = true; resultPanel.classList.add('hidden'); status.textContent = 'Verifying invitation…'; status.dataset.state = 'neutral';
  try {
    const response = await fetch('/v1/dashboard/owner-invitations/accept', {
      method: 'POST', cache: 'no-store', credentials: 'same-origin', redirect: 'error',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ invitationToken: $('invitation-token').value.trim(), displayName: $('display-name').value.trim(),
        password: $('invitation-password').value, deviceId: crypto.randomUUID(), deviceLabel: $('device-label').value.trim() })
    });
    const body = await response.json().catch(() => ({}));
    if (!response.ok) throw new Error(body.error ?? `Request failed (${response.status})`);
    $('invitation-token').value = ''; $('invitation-password').value = '';
    $('accepted-shop-id').textContent = body.shopId; $('accepted-device-id').textContent = body.deviceId;
    $('owner-sign-in-link').href = `/owner/?shopId=${encodeURIComponent(body.shopId)}&deviceId=${encodeURIComponent(body.deviceId)}`;
    resultPanel.classList.remove('hidden'); status.textContent = 'Invitation accepted. Continue to the owner dashboard and sign in with your account password.'; status.dataset.state = 'success';
  } catch (error) { status.textContent = error instanceof Error ? error.message : 'The invitation could not be accepted.'; status.dataset.state = 'error'; }
  finally { button.disabled = false; }
});
