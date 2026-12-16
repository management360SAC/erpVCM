import { useMemo, useState } from 'react'
import {
  Avatar,
  Box,
  Button,
  Card,
  Divider,
  IconButton,
  Popover,
  Stack,
  Typography,
} from '@mui/material'
import LockResetIcon from '@mui/icons-material/LockReset'
import PowerSettingsNewIcon from '@mui/icons-material/PowerSettingsNew'
import CloseIcon from '@mui/icons-material/Close'
import { resetPassword } from '../apis/auth'
import { clearSession, readSession } from '../apis/session'
import { useNavigate } from 'react-router-dom'
import { getCurrentRole, roleLabel } from '../utils/auth'
import { normalizeRole } from '../utils/jwt'

type UserMenuProps = {
  name?: string
  role?: string
  email?: string
  phone?: string
  avatarUrl?: string
}

function getInitials(fullName?: string) {
  if (!fullName) return 'U'
  const parts = fullName.trim().split(/\s+/)
  const first = parts[0]?.[0] || ''
  const last = parts.length > 1 ? parts[parts.length - 1][0] : ''
  return (first + last).toUpperCase()
}

export default function UserMenu(props: UserMenuProps) {
  const nav = useNavigate()
  const [anchorEl, setAnchorEl] = useState<HTMLElement | null>(null)
  const [loadingReset, setLoadingReset] = useState(false)

  const {
    name,
    role,
    email,
    phone,
    avatarUrl,
  } = useMemo(() => {
    const ls = (k: string) => readSession(k) || undefined
    return {
      name: props.name ?? ls('userFullName') ?? ls('nombre') ?? ls('name') ?? 'Usuario',
      role: normalizeRole(props.role ?? ls('role') ?? ls('rol')) || getCurrentRole(),
      email: props.email ?? ls('email') ?? '',
      phone: props.phone ?? ls('phone') ?? ls('celular') ?? '',
      // ⬇⬇ Fallback a la imagen pública
      avatarUrl: props.avatarUrl ?? ls('avatarUrl') ?? '/images/user.png',
    }
  }, [props])

  const open = Boolean(anchorEl)
  const handleOpen = (e: React.MouseEvent<HTMLElement>) => setAnchorEl(e.currentTarget)
  const handleClose = () => setAnchorEl(null)

  const handleReset = async () => {
    if (!email) return
    try {
      setLoadingReset(true)
      await resetPassword(email)
      alert('Se envió el reinicio de contraseña al correo del usuario.')
    } catch {
      alert('No se pudo solicitar el reinicio de contraseña.')
    } finally {
      setLoadingReset(false)
    }
  }

  const handleLogout = () => {
    clearSession()
    nav('/login', { replace: true })
  }

  return (
    <>
      {/* Botón de avatar en AppBar */}
      <IconButton onClick={handleOpen} size="small" sx={{ ml: 1 }} aria-label="Abrir menú de usuario">
        <Avatar
          src={avatarUrl || '/images/user.png'}
          alt={`Avatar de ${name}`}
          sx={{ width: 40, height: 40 }}
        >
          {!avatarUrl && getInitials(name)}
        </Avatar>
      </IconButton>

      {/* Popover de perfil */}
      <Popover
        open={open}
        onClose={handleClose}
        anchorEl={anchorEl}
        anchorOrigin={{ vertical: 'bottom', horizontal: 'right' }}
        transformOrigin={{ vertical: 'top', horizontal: 'right' }}
        PaperProps={{ sx: { borderRadius: 3, p: 0 } }}
      >
        <Card elevation={0} sx={{ p: 3, width: 420, borderRadius: 3 }}>
          <Stack direction="row" justifyContent="space-between" alignItems="start">
            <Typography variant="h6" fontWeight={800}>
              Perfil de Usuario
            </Typography>
            <IconButton size="small" onClick={handleClose} aria-label="Cerrar perfil">
              <CloseIcon />
            </IconButton>
          </Stack>

          <Stack direction="row" spacing={2} alignItems="center" sx={{ mt: 2 }}>
            <Avatar
              src={avatarUrl || '/images/user.png'}
              alt={`Avatar de ${name}`}
              sx={{ width: 76, height: 76, fontSize: 28 }}
            >
              {!avatarUrl && getInitials(name)}
            </Avatar>

            <Box>
              <Typography variant="h6" fontWeight={800} sx={{ lineHeight: 1.2 }}>
                {name}
              </Typography>
              <Typography sx={{ mt: .5 }} color="text.secondary">
                <strong>Rol:</strong> {roleLabel(role) || 'Sin rol'}
              </Typography>
              {phone && (
                <Typography color="text.secondary">
                  <strong>N°</strong> {phone}
                </Typography>
              )}
              {email && (
                <Typography color="text.secondary">
                  <strong>✉</strong> {email}
                </Typography>
              )}
            </Box>
          </Stack>

          <Divider sx={{ my: 2 }} />

          <Stack spacing={1.5}>
            <Button
              variant="contained"
              startIcon={<LockResetIcon />}
              onClick={handleReset}
              disabled={loadingReset || !email}
              sx={{ py: 1.2, fontWeight: 700 }}
            >
              {loadingReset ? 'Enviando…' : 'Reiniciar contraseña'}
            </Button>
            <Button
              variant="outlined"
              startIcon={<PowerSettingsNewIcon />}
              onClick={handleLogout}
              sx={{ py: 1.2, fontWeight: 700 }}
            >
              Cerrar sesión
            </Button>
          </Stack>
        </Card>
      </Popover>
    </>
  )
}
