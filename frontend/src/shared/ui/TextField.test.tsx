import { describe, expect, it } from 'vitest'
import { render, screen } from '@testing-library/react'
import { useForm } from 'react-hook-form'
import { TextField } from './TextField'

interface TestFormProps {
  type?: 'text' | 'password' | 'email'
  placeholder?: string
  error?: string
  disabled?: boolean
  autoComplete?: string
  required?: boolean
}

/** Wrapper mínimo que provee un `register()` de react-hook-form válido. */
function TestForm({ type, placeholder, error, disabled, autoComplete, required }: TestFormProps) {
  const { register } = useForm<{ field: string }>()
  return (
    <TextField
      id="field"
      label="Campo de prueba"
      type={type}
      placeholder={placeholder}
      autoComplete={autoComplete}
      error={error}
      disabled={disabled}
      required={required}
      register={register('field')}
    />
  )
}

describe('TextField', () => {
  it('renderiza un label asociado al input vía htmlFor/id', () => {
    render(<TestForm />)
    const input = screen.getByLabelText(/campo de prueba/i)
    expect(input).toBeInTheDocument()
    expect(input).toHaveAttribute('id', 'field')
  })

  it('type por default es "text"', () => {
    render(<TestForm />)
    expect(screen.getByLabelText(/campo de prueba/i)).toHaveAttribute('type', 'text')
  })

  it('type="password" aplica placeholder default de bullets', () => {
    render(<TestForm type="password" />)
    const input = screen.getByLabelText(/campo de prueba/i)
    expect(input).toHaveAttribute('type', 'password')
    expect(input).toHaveAttribute('placeholder', '••••••••')
  })

  it('placeholder custom sobreescribe el default de password', () => {
    render(<TestForm type="password" placeholder="tu clave" />)
    expect(screen.getByLabelText(/campo de prueba/i)).toHaveAttribute('placeholder', 'tu clave')
  })

  it('cuando hay error: muestra mensaje con role="alert" y aplica aria-invalid', () => {
    render(<TestForm error="Campo requerido" />)
    const input = screen.getByLabelText(/campo de prueba/i)
    expect(input).toHaveAttribute('aria-invalid', 'true')
    expect(input).toHaveAttribute('aria-describedby', 'field-error')
    const alert = screen.getByRole('alert')
    expect(alert).toHaveTextContent('Campo requerido')
    expect(alert).toHaveAttribute('id', 'field-error')
  })

  it('en error, el foco también se pinta de rojo, no solo el borde', () => {
    // El campo de texto es el ÚNICO de los cinco que cambia el anillo de foco cuando hay
    // error: el select y el de fecha solo cambian el borde. Es una pieza aparte del molde
    // justamente por eso, y sin esta línea se puede soltar sin que nada falle.
    render(<TestForm error="mal" />)
    const clases = screen.getByLabelText(/campo de prueba/i).className.split(/\s+/)
    expect(clases).toContain('border-danger-border-strong')
    expect(clases).toContain('focus:ring-danger')
    expect(clases).toContain('focus:border-danger')
  })

  it('deshabilitado, se ve apagado y no solo por el tono', () => {
    // El texto apagado y el tipeado se distinguen por el color, y esa distancia depende de dos
    // tokens que pueden moverse por otro motivo; el fondo tampoco ayuda, que separa 1.05 del
    // normal. La opacidad es la señal que sobrevive a cualquier ajuste de la escala de grises.
    render(<TestForm disabled />)
    const clases = screen.getByLabelText(/campo de prueba/i).className.split(/\s+/)
    expect(clases).toContain('disabled:opacity-60')
    expect(clases).toContain('disabled:text-fg-subtle')
  })

  it('sin error: no aplica aria-invalid ni aria-describedby', () => {
    render(<TestForm />)
    const input = screen.getByLabelText(/campo de prueba/i)
    expect(input).toHaveAttribute('aria-invalid', 'false')
    expect(input).not.toHaveAttribute('aria-describedby')
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('disabled=true deja el input no editable', () => {
    render(<TestForm disabled />)
    expect(screen.getByLabelText(/campo de prueba/i)).toBeDisabled()
  })

  it('autoComplete se aplica al input', () => {
    render(<TestForm autoComplete="username" />)
    expect(screen.getByLabelText(/campo de prueba/i)).toHaveAttribute('autocomplete', 'username')
  })

  it('obligatorio: lo anuncia y lo marca con un asterisco que no entra en el nombre', () => {
    render(<TestForm required />)
    const input = screen.getByRole('textbox', { name: 'Campo de prueba' })
    expect(input).toHaveAttribute('aria-required', 'true')
    const asterisco = screen.getByText('*', { exact: false, selector: 'label span' })
    expect(asterisco).toHaveAttribute('aria-hidden', 'true')
    expect(asterisco.textContent).toBe(' *')
  })

  it('sin la marca de obligatorio, ni aria-required ni asterisco', () => {
    render(<TestForm />)
    expect(screen.getByRole('textbox', { name: 'Campo de prueba' })).not.toHaveAttribute('aria-required')
    expect(document.querySelector('label')?.textContent).toBe('Campo de prueba')
  })
})
