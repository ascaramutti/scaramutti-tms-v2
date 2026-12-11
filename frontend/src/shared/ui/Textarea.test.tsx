import { describe, expect, it } from 'vitest'
import { render, screen } from '@testing-library/react'
import { useForm } from 'react-hook-form'
import { Textarea } from './Textarea'

function TestForm({ required }: { required?: boolean }) {
  const { register } = useForm<{ field: string }>()
  return <Textarea id="field" label="Campo de prueba" required={required} register={register('field')} />
}

describe('Textarea', () => {
  it('obligatorio: lo anuncia y lo marca con un asterisco que no entra en el nombre', () => {
    render(<TestForm required />)
    const textarea = screen.getByRole('textbox', { name: 'Campo de prueba' })
    expect(textarea).toHaveAttribute('aria-required', 'true')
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
